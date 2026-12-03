# Installed CLI verification

Use a full JDK 21 and Python 3.9+ on macOS or Linux, from the repository root.
These gates run independently of Gradle's test task. Both runners take the
installed distribution path explicitly.

```sh
./gradlew :interfaces:cli:installDist
verification=interfaces/cli/verification/subprocess
dist=interfaces/cli/build/install/thermora
java --source 21 "$verification/LauncherVerification.java" "$dist" "$verification"
python3 "$verification/verify_pipes.py" "$dist"
```

The Java driver checks launcher stdout, stderr and exit codes. Help and version
must finish with stdin still open. The driver also compiles and runs the
descriptor ownership probe in a separate JVM. The probe writes exact markers
to both descriptors on either side of closing the borrowed wrappers.

Fixtures are frozen bytes from the accepted 0.7.0 launcher and transport
replays. The valid and failing sealed-housing requests use the accepted minimal
and full model inputs. The valid request deliberately omits the final LF.
Machine output is compared byte for byte. Help preserves its inner LFs and the
handler's platform-specific final line separator.

The Python runner checks real pipes. On Linux it queries the actual large
pipe with `F_GETPIPE_SZ`. On Darwin 25 it uses the 64 KiB bound from
[Apple's XNU buffer sizes](https://github.com/apple-oss-distributions/xnu/blob/xnu-12377.101.15/bsd/kern/sys_pipe.c#L288)
and [default `PIPE_SIZE`](https://github.com/apple-oss-distributions/xnu/blob/xnu-12377.101.15/bsd/sys/pipe.h#L68-L82).
Other Darwin generations require qualification. An unknown capacity or a pipe
large enough to hold the response before reader closure fails as an
infrastructure error. No required case is skipped.

For the large case, the runner pads a schema only in a temporary copy of the
installed distribution and checks the complete 251835-byte response against the
accepted SHA-256. It then reads exactly the approved 128-byte prefix and closes
the reader. The unread pipe sample is diagnostic only. Bytes consumed by the
test need not equal all bytes accepted by the kernel. For the small case, the
child exits with the reader open before the test reads its prefix.

Ordinary child deadlines are 20 seconds, pipe-case deadlines are 30 seconds,
and cleanup is bounded by 5 seconds. Captures are bounded at 1 MiB for stdout and
64 KiB for stderr. The pipe runner self-tests timeout, descendant cleanup and
TERM-to-KILL escalation using isolated POSIX process groups. The Java driver
terminates the child and descendants still visible to `ProcessHandle` during
cleanup. Runner exits are 0 for pass, 1 for a CLI contract
violation, 2 for an infrastructure failure and 124 for timeout.

The existing Ubuntu workflow runs both gates after installation. The POSIX
runner requires real pipes, process groups, `FIONREAD`, and the capacity
qualification above. Windows launcher, pipe semantics and descriptor behavior
are outside this gate.
