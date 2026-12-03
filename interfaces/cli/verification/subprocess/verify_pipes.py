"""Verify the installed Thermora launcher with real POSIX pipes."""
import argparse
import array
from contextlib import contextmanager
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import selectors
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import zipfile

if os.name == "posix":
    import fcntl
    import termios

FIXTURES = Path(__file__).resolve().parent / "fixtures"
PIPE_SECONDS = 30
PROCESS_SECONDS = 20
CLEANUP_SECONDS = 5
STDOUT_LIMIT = 1024 * 1024
STDERR_LIMIT = 64 * 1024
PREFIX_SIZE = 128
LARGE_LENGTH = 251835
LARGE_SHA256 = "6b900a17d110fc98b2b7c6d5c75c3aa8ade0909f60e75ba86ab2042a1f9af86d"
SCHEMA_ARGS = ("describe-model", "sealed-housing-legacy", "--schema", "input")
SCHEMA_ENTRY = "model-v1/SealedHousingLegacyInput.schema.json"


class ContractViolation(Exception):
    pass


class InfrastructureFailure(Exception):
    pass


class DeadlineExceeded(Exception):
    pass


def require(condition, message):
    if not condition:
        raise ContractViolation(message)


def remaining(deadline, name):
    seconds = deadline - time.monotonic()
    if seconds <= 0:
        raise DeadlineExceeded(name)
    return seconds


def wait(child, deadline, name):
    try:
        return child.wait(timeout=remaining(deadline, name))
    except subprocess.TimeoutExpired as error:
        raise DeadlineExceeded(name) from error


def signal_group(child, sig):
    try:
        os.killpg(child.pid, sig)
    except ProcessLookupError:
        pass


def cleanup(child):
    deadline = time.monotonic() + CLEANUP_SECONDS
    try:
        # The group can still contain descendants after the root has exited.
        signal_group(child, signal.SIGTERM)
        try:
            child.wait(timeout=1)
        except subprocess.TimeoutExpired:
            pass
        finally:
            signal_group(child, signal.SIGKILL)
        try:
            wait(child, deadline, "process cleanup")
        except DeadlineExceeded as error:
            raise InfrastructureFailure(f"could not reap PID {child.pid}") from error
    finally:
        for channel in (child.stdin, child.stdout, child.stderr):
            if channel is not None:
                channel.close()


@contextmanager
def spawned(command, env, **channels):
    options = dict(stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    options.update(channels)
    child = subprocess.Popen(command, env=env, start_new_session=True, bufsize=0, **options)
    try:
        yield child
    finally:
        cleanup(child)


def queued_bytes(stream):
    queued = array.array("i", [0])
    fcntl.ioctl(stream.fileno(), termios.FIONREAD, queued, True)
    return queued[0]


def select_ready(selector, deadline, name):
    events = selector.select(remaining(deadline, name))
    if not events:
        raise DeadlineExceeded(name)
    return events


def exchange(child, deadline, name, *, input_bytes=None, stdout=None, prefix_count=None, pipe_sample=False):
    """Drain both channels and feed stdin within one deadline; prefix reads never overread."""
    stdout = child.stdout if stdout is None else stdout
    out = bytearray()
    err = bytearray()
    cursor = 0
    queued = None
    with selectors.DefaultSelector() as selector:
        for stream, data, limit in ((stdout, out, prefix_count or STDOUT_LIMIT),
                                    (child.stderr, err, STDERR_LIMIT)):
            if stream is not None and not stream.closed:
                os.set_blocking(stream.fileno(), False)
                selector.register(stream, selectors.EVENT_READ, (data, limit))
        if input_bytes is not None:
            if not input_bytes:
                child.stdin.close()
            else:
                os.set_blocking(child.stdin.fileno(), False)
                selector.register(child.stdin, selectors.EVENT_WRITE)
        while selector.get_map():
            for key, direction in select_ready(selector, deadline, name):
                stream = key.fileobj
                try:
                    if direction == selectors.EVENT_WRITE:
                        cursor += os.write(stream.fileno(), input_bytes[cursor:cursor + 8192])
                        if cursor == len(input_bytes):
                            selector.unregister(stream)
                            stream.close()
                        continue
                    data, limit = key.data
                    allowance = min(8192, limit - len(data) + (0 if data is out and prefix_count else 1))
                    chunk = os.read(stream.fileno(), allowance)
                except BlockingIOError:
                    continue
                except BrokenPipeError as error:
                    raise ContractViolation(f"{name}: stdin closed before the request was sent") from error
                data.extend(chunk)
                if len(data) > limit:
                    raise ContractViolation(f"{name}: output capture exceeded {limit} bytes")
                if not chunk or (data is out and len(out) == prefix_count):
                    if data is out and pipe_sample and chunk:
                        queued = queued_bytes(stream)
                    selector.unregister(stream)
                    stream.close()
    if prefix_count is not None:
        require(len(out) == prefix_count, f"{name}: EOF after {len(out)} of {prefix_count} prefix bytes")
    return wait(child, deadline, name), bytes(out), bytes(err), queued


def read_exact(stream, size, deadline, name):
    out = bytearray()
    with selectors.DefaultSelector() as selector:
        os.set_blocking(stream.fileno(), False)
        selector.register(stream, selectors.EVENT_READ)
        while len(out) < size:
            select_ready(selector, deadline, name)
            try:
                part = os.read(stream.fileno(), size - len(out))
            except BlockingIOError:
                continue
            require(part, f"{name}: EOF after {len(out)} of {size} bytes")
            out.extend(part)
    return bytes(out)


@contextmanager
def pipe():
    read, write = os.pipe()
    with os.fdopen(read, "rb", buffering=0) as reader, os.fdopen(write, "wb", buffering=0) as writer:
        yield reader, writer


def verify(name, actual, expected_exit, expected_out=b"", expected_err=b""):
    code, out, err, queued = actual
    require(code == expected_exit, f"{name}: exit={code}, expected {expected_exit}; stderr={err[:200]!r}")
    require(out == expected_out, f"{name}: stdout differs ({len(out)} B vs {len(expected_out)} B)")
    require(err == expected_err, f"{name}: stderr differs ({len(err)} B, first bytes {err[:200]!r})")
    suffix = "" if queued is None else f" unread_pipe_sample={queued} B"
    print(f"PASS {name} exit={code} captured_stdout={len(out)} B stderr={len(err)} B{suffix}")


def closed_cases(launcher, env, write_failure, request):
    for name, args, close_out, close_err, code, diagnostic in (
        ("closed-machine-stdout", ("version",), True, False, 4, write_failure),
        ("closed-help-stdout", ("help",), True, False, 4, b""),
        ("closed-command-stderr", ("unknown-audit-command",), False, True, 2, b""),
        ("both-readers-closed", ("version",), True, True, 4, b""),
    ):
        with pipe() as (out_reader, out_writer), pipe() as (err_reader, err_writer):
            out_reader.close()
            err_reader.close()
            deadline = time.monotonic() + PIPE_SECONDS
            with spawned([launcher, *args], env,
                         stdout=out_writer if close_out else subprocess.PIPE,
                         stderr=err_writer if close_err else subprocess.PIPE) as child:
                out_writer.close()
                err_writer.close()
                actual = exchange(child, deadline, name)
        verify(name, actual, code, expected_err=diagnostic)

    name = "validate-reader-closed-before-request"
    deadline = time.monotonic() + PIPE_SECONDS
    with spawned([launcher, "validate"], env, stdin=subprocess.PIPE) as child:
        child.stdout.close()
        actual = exchange(child, deadline, name, input_bytes=request)
    verify(name, actual, 4, expected_err=write_failure)


def enlarged_schema_distribution(distribution, destination):
    shutil.copytree(distribution, destination)
    matches = []
    for jar in sorted((destination / "lib").glob("*.jar")):
        with zipfile.ZipFile(jar) as archive:
            if SCHEMA_ENTRY in archive.namelist():
                matches.append(jar)
    if len(matches) != 1:
        raise InfrastructureFailure(f"expected exactly one archive containing {SCHEMA_ENTRY}")
    jar, = matches
    replacement = jar.with_suffix(".tmp")
    with zipfile.ZipFile(jar) as source, zipfile.ZipFile(replacement, "w") as target:
        payload = json.loads(source.read(SCHEMA_ENTRY))
        payload["description"] = "Z" * (240 * 1024)
        padded = json.dumps(payload, ensure_ascii=True, separators=(",", ":")).encode()
        if len(padded) >= 256 * 1024:
            raise InfrastructureFailure("large fixture exceeds the schema input budget")
        for entry in source.infolist():
            target.writestr(entry, padded if entry.filename == SCHEMA_ENTRY else source.read(entry))
    replacement.replace(jar)
    return destination / "bin" / "thermora"


def pipe_capacity(reader):
    if sys.platform.startswith("linux") and hasattr(fcntl, "F_GETPIPE_SZ"):
        return fcntl.fcntl(reader.fileno(), fcntl.F_GETPIPE_SZ), "Linux F_GETPIPE_SZ"
    if sys.platform == "darwin" and platform.release().split(".")[0] == "25":
        # Darwin 25 XNU pipesize_blocks tops out at 4 * PIPE_SIZE (64 KiB).
        # fstat is only the active pipe size; the kernel can grow the pipe during write.
        return 64 * 1024, "Darwin 25 XNU buffer bound"
    raise InfrastructureFailure("pipe capacity is unqualified for this OS/kernel")


def large_response(distribution, env, write_failure):
    prefix = (FIXTURES / "large-schema.prefix").read_bytes()
    if len(prefix) != PREFIX_SIZE:
        raise InfrastructureFailure("approved large prefix fixture must be exactly 128 bytes")
    with tempfile.TemporaryDirectory(prefix="thermora pipe ") as temp:
        launcher = enlarged_schema_distribution(distribution, Path(temp) / "installed CLI")
        with spawned([launcher, *SCHEMA_ARGS], env) as child:
            code, reference, err, _ = exchange(child, time.monotonic() + PIPE_SECONDS, "large-schema-reference")
        require(code == 0 and not err, f"large reference: exit={code}, stderr={err[:200]!r}")
        require(len(reference) == LARGE_LENGTH and hashlib.sha256(reference).hexdigest() == LARGE_SHA256,
                "large reference differs from the approved 251835-byte SHA-256")
        require(reference[:PREFIX_SIZE] == prefix, "large reference prefix differs from approved fixture")
        print(f"PASS large-schema-reference exit={code} stdout={len(reference)} B approved SHA-256")

        name = "large-reader-closes-after-128"
        with pipe() as (reader, writer):
            capacity, basis = pipe_capacity(reader)
            if capacity + PREFIX_SIZE >= LARGE_LENGTH:
                raise InfrastructureFailure(f"large response could fit before reader closes: {basis}={capacity}")
            print(f"Qualified large pipe capacity bound: {capacity} B ({basis})")
            deadline = time.monotonic() + PIPE_SECONDS
            with spawned([launcher, *SCHEMA_ARGS], env, stdout=writer) as child:
                writer.close()
                actual = exchange(child, deadline, name, stdout=reader, prefix_count=PREFIX_SIZE, pipe_sample=True)
        if actual[3] is None or actual[3] > capacity:
            raise InfrastructureFailure("observed unread pipe bytes do not fit the qualified capacity")
        verify(name, actual, 4, prefix, write_failure)


def small_response(launcher, env):
    name = "small-response-accepted-before-reader-closes"
    reference = (FIXTURES / "version.stdout").read_bytes()
    if len(reference) != 159:
        raise InfrastructureFailure("approved small response fixture must be 159 bytes")
    deadline = time.monotonic() + PIPE_SECONDS
    with pipe() as (reader, writer):
        with spawned([launcher, "version"], env, stdout=writer) as child:
            writer.close()
            # Leave stdout unread until the child exits, while draining stderr.
            code, _, err, _ = exchange(child, deadline, name)
            prefix = read_exact(reader, PREFIX_SIZE, deadline, name)
            queued = queued_bytes(reader)
            reader.close()
    require(queued == len(reference) - PREFIX_SIZE, f"{name}: unread bytes={queued}, expected 31")
    verify(name, (code, prefix, err, queued), 0, reference[:PREFIX_SIZE])


def cleanup_self_test(env):
    # The readiness message comes from the descendant through stdout. The leader
    # reaps that descendant on SIGTERM. A second worker ignores SIGTERM to test escalation.
    source = r"""
import os, signal, subprocess, sys

if sys.argv[1] == 'descendant':
    child = subprocess.Popen([sys.executable, '-c',
        "import signal; print('ready', flush=True); signal.pause()"], stdout=subprocess.PIPE)
    def shutdown(sig, frame):
        child.wait(timeout=2)
        sys.exit(0)
    signal.signal(signal.SIGTERM, shutdown)
    if child.stdout.readline() != b'ready\n':
        sys.exit(2)
    child.stdout.close()
    print(f'{child.pid:012d}', flush=True)
else:
    signal.signal(signal.SIGTERM, signal.SIG_IGN)
    print(f'{os.getpid():012d}', flush=True)
while True:
    signal.pause()
"""
    for mode in ("descendant", "kill"):
        with spawned([sys.executable, "-c", source, mode], env) as child:
            ready = read_exact(child.stdout, 13, time.monotonic() + PROCESS_SECONDS, f"self-test {mode} readiness")
            pid = int(ready)
            try:
                exchange(child, time.monotonic() + 0.15, f"self-test {mode} controlled deadline")
            except DeadlineExceeded:
                pass
            else:
                raise InfrastructureFailure(f"cleanup self-test {mode} did not time out")
        expected = 0 if mode == "descendant" else -signal.SIGKILL
        if child.returncode != expected:
            raise InfrastructureFailure(f"cleanup self-test {mode} child exit {child.returncode}, expected {expected}")
        try:
            os.kill(pid, 0)
        except ProcessLookupError:
            pass
        else:
            raise InfrastructureFailure(f"cleanup self-test {mode} left PID {pid} present")
        print(f"PASS timeout-cleanup-{mode} timed out, terminated and reaped PID {pid}")


def check_java(env):
    java_home = env.get("JAVA_HOME")
    java = str(Path(java_home) / "bin" / "java") if java_home else shutil.which("java")
    if java is None or not os.access(java, os.X_OK):
        raise InfrastructureFailure("set JAVA_HOME or PATH to JDK 21")
    with spawned([java, "-version"], env) as child:
        status, out, err, _ = exchange(child, time.monotonic() + PROCESS_SECONDS, "java prerequisite")
    if status != 0 or not re.search(rb'version "21[."]', out + err):
        raise InfrastructureFailure("the installed launcher must run with JDK 21")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("distribution", type=Path, help="installed Thermora distribution directory")
    args = parser.parse_args()
    try:
        distribution = args.distribution.resolve()
        launcher = distribution / "bin" / "thermora"
        if not os.access(launcher, os.X_OK) or not (distribution / "lib").is_dir():
            raise InfrastructureFailure(f"install the executable distribution first: {distribution}")
        if not (sys.platform == "darwin" or sys.platform.startswith("linux")):
            raise InfrastructureFailure("the pipe gate supports qualified macOS and Linux hosts")
        env = dict(os.environ, LC_ALL="C")
        for key in ("JAVA_OPTS", "THERMORA_OPTS", "JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH"):
            env.pop(key, None)
        check_java(env)
        cleanup_self_test(env)
        write_failure = (FIXTURES / "write-failure.stderr").read_bytes()
        request = (FIXTURES / "calculate.stdin").read_bytes()
        closed_cases(launcher, env, write_failure, request)
        large_response(distribution, env, write_failure)
        small_response(launcher, env)
    except DeadlineExceeded as error:
        print(f"TIMEOUT: {error}", file=sys.stderr)
        return 124
    except ContractViolation as error:
        print(f"CLI CONTRACT VIOLATION: {error}", file=sys.stderr)
        return 1
    except (InfrastructureFailure, OSError, ValueError, zipfile.BadZipFile, KeyboardInterrupt) as error:
        print(f"INFRASTRUCTURE FAILURE: {error}", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
