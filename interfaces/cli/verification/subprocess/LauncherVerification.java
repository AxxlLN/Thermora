import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class LauncherVerification {
    private static final long TIMEOUT_SECONDS = 20;
    private static final long CLEANUP_SECONDS = 5;
    private static final int STDOUT_LIMIT = 1024 * 1024;
    private static final int STDERR_LIMIT = 64 * 1024;
    private static final byte[] EMPTY = new byte[0];

    private record Output(int exit, byte[] stdout, byte[] stderr) {}

    private record Scenario(String name, List<String> args, String input, String stdout, String stderr,
                            int exit, boolean leaveStdinOpen) {}

    private static final class ContractViolation extends Exception {
        ContractViolation(String message) { super(message); }
    }

    public static void main(String[] args) {
        try {
            if (args.length != 2) {
                throw new IllegalArgumentException("Usage: LauncherVerification <installed-dist> <verification-dir>");
            }
            if (Runtime.version().feature() != 21 || System.getProperty("os.name").startsWith("Windows")) {
                throw new IllegalArgumentException("The launcher gate requires a POSIX launcher and full JDK 21");
            }
            verify(Path.of(args[0]).toAbsolutePath(), Path.of(args[1]).toAbsolutePath());
        } catch (TimeoutException failure) {
            System.err.println("TIMEOUT: " + failure.getMessage());
            System.exit(124);
        } catch (ContractViolation failure) {
            System.err.println("CLI CONTRACT VIOLATION: " + failure.getMessage());
            System.exit(1);
        } catch (Exception failure) {
            System.err.println("INFRASTRUCTURE FAILURE: " + failure);
            System.exit(2);
        }
    }

    private static void verify(Path distribution, Path verification) throws Exception {
        Path launcher = distribution.resolve("bin/thermora");
        Path lib = distribution.resolve("lib");
        Path jdk = Path.of(System.getProperty("java.home"));
        if (!Files.isExecutable(launcher) || !Files.isDirectory(lib) ||
                !Files.isExecutable(jdk.resolve("bin/javac"))) {
            throw new IOException("Install the CLI and run with a full JDK 21: " + distribution);
        }
        Path fixtures = verification.resolve("fixtures");
        byte[] valid = fixture(fixtures, "calculate.stdin");
        if (valid.length == 0 || valid[valid.length - 1] == '\n') {
            throw new IOException("The approved calculate request must omit the final LF");
        }

        List<Scenario> cases = List.of(
                new Scenario("help", List.of("help"), null, "help.stdout", null, 0, true),
                new Scenario("version", List.of("version"), null, "version.stdout", null, 0, true),
                new Scenario("version-short", List.of("-v"), null, "version.stdout", null, 0, false),
                new Scenario("version-long", List.of("--version"), null, "version.stdout", null, 0, false),
                new Scenario("list-models", List.of("list-models"), null, "list-models.stdout", null, 0, false),
                new Scenario("describe-model", List.of("describe-model", "sealed-housing-legacy"),
                        null, "describe-model.stdout", null, 0, false),
                new Scenario("calculate-no-final-lf", List.of("calculate"), "calculate.stdin",
                        "calculate.stdout", null, 0, false),
                new Scenario("malformed-json", List.of("validate"), "malformed.stdin", "malformed.stdout", null, 2, false),
                new Scenario("unknown-command", List.of("audit-missing"), null, null, "unknown.stderr", 2, false),
                new Scenario("calculation-failure", List.of("calculate"), "calculation-failure.stdin",
                        "calculation-failure.stdout", null, 3, false)
        );

        for (var test : cases) {
            List<String> command = new ArrayList<>(List.of(launcher.toString()));
            command.addAll(test.args());
            byte[] expectedOut = fixture(fixtures, test.stdout());
            if (test.name().equals("help")) {
                // Kotlin trimIndent supplies the inner LFs; the handler appends the platform terminator.
                if (expectedOut.length == 0 || expectedOut[expectedOut.length - 1] != '\n') {
                    throw new IOException("The approved help fixture must end in LF");
                }
                String fixtureBody = new String(expectedOut, 0, expectedOut.length - 1, StandardCharsets.UTF_8);
                expectedOut = utf8(fixtureBody + System.lineSeparator());
            }
            Output actual = run(test.name(), command, fixture(fixtures, test.input()), test.leaveStdinOpen(), jdk);
            verifyOutput(test.name(), actual, test.exit(), expectedOut, fixture(fixtures, test.stderr()));
            if (test.leaveStdinOpen()) {
                System.out.println("  stdin left open until process exit");
            }
        }

        verifyOwnership(verification.resolve("DescriptorOwnershipProbe.java"), lib, jdk);
    }

    private static void verifyOwnership(Path source, Path lib, Path jdk) throws Exception {
        Path classes = Files.createTempDirectory("thermora ownership ");
        try {
            String libs = lib.resolve("*").toString();
            var compile = run("ownership compilation", List.of(jdk.resolve("bin/javac").toString(), "--release", "21",
                    "-cp", libs, "-d", classes.toString(), source.toString()), EMPTY, false, jdk);
            if (compile.exit() != 0) {
                throw new IOException("Descriptor probe compilation failed: "
                        + new String(compile.stderr(), StandardCharsets.UTF_8));
            }
            var result = run("descriptor-ownership", List.of(jdk.resolve("bin/java").toString(),
                    "-cp", classes + java.io.File.pathSeparator + libs, "DescriptorOwnershipProbe"), EMPTY, false, jdk);
            verifyOutput("descriptor-ownership", result, 0, utf8("first-out\nsecond-out\n"), utf8("first-err\nsecond-err\n"));
        } finally {
            // javac emits one class for this probe.
            Files.deleteIfExists(classes.resolve("DescriptorOwnershipProbe.class"));
            Files.delete(classes);
        }
    }

    private static byte[] fixture(Path fixtures, String name) throws IOException {
        return name == null ? EMPTY : Files.readAllBytes(fixtures.resolve(name));
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static Output run(String name, List<String> command, byte[] input, boolean leaveStdinOpen, Path jdk)
            throws Exception {
        var builder = new ProcessBuilder(command);
        var env = builder.environment();
        for (String key : List.of("JAVA_OPTS", "THERMORA_OPTS", "JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS",
                "_JAVA_OPTIONS", "CLASSPATH")) {
            env.remove(key);
        }
        env.put("JAVA_HOME", jdk.toString());
        env.put("LC_ALL", "C");

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        var process = builder.start();
        var workers = Executors.newVirtualThreadPerTaskExecutor();
        Throwable original = null;
        try {
            Future<byte[]> stdout = workers.submit(() -> capture(name + " stdout", process.getInputStream(), STDOUT_LIMIT));
            Future<byte[]> stderr = workers.submit(() -> capture(name + " stderr", process.getErrorStream(), STDERR_LIMIT));
            Future<?> stdin = leaveStdinOpen ? null : workers.submit(() -> {
                try (var stream = process.getOutputStream()) {
                    stream.write(input);
                }
                return null;
            });
            if (!process.waitFor(remaining(deadline), TimeUnit.NANOSECONDS)) {
                throw new TimeoutException();
            }
            byte[] out = stdout.get(remaining(deadline), TimeUnit.NANOSECONDS);
            byte[] err = stderr.get(remaining(deadline), TimeUnit.NANOSECONDS);
            if (stdin != null) stdin.get(remaining(deadline), TimeUnit.NANOSECONDS);
            return new Output(process.exitValue(), out, err);
        } catch (TimeoutException failure) {
            var timeout = new TimeoutException(name + " exceeded " + TIMEOUT_SECONDS + " seconds");
            original = timeout;
            throw timeout;
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof ContractViolation contract) {
                original = contract;
                throw contract;
            }
            var io = new IOException(name + " stream I/O failed", failure.getCause());
            original = io;
            throw io;
        } catch (Exception | Error failure) {
            original = failure;
            throw failure;
        } finally {
            try {
                cleanup(process, workers);
            } catch (Exception failure) {
                var cleanup = new IOException(name + " cleanup failed", failure);
                if (original != null) cleanup.addSuppressed(original);
                throw cleanup;
            }
        }
    }

    private static long remaining(long deadline) {
        return Math.max(0, deadline - System.nanoTime());
    }

    private static void cleanup(Process process, java.util.concurrent.ExecutorService workers) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(CLEANUP_SECONDS);
        List<ProcessHandle> descendants;
        try (var children = process.descendants()) {
            descendants = children.toList();
        }
        try {
            for (var child : descendants) child.destroy();
            if (process.isAlive()) process.destroy();
            process.waitFor(250, TimeUnit.MILLISECONDS);
        } finally {
            for (var child : descendants) if (child.isAlive()) child.destroyForcibly();
            if (process.isAlive()) process.destroyForcibly();
            workers.shutdownNow();
        }
        if (!process.waitFor(remaining(deadline), TimeUnit.NANOSECONDS)) {
            throw new IOException("Could not reap child " + process.pid());
        }
        // Closing stdin here also covers the cases that deliberately kept it open.
        process.getOutputStream().close();
        if (!workers.awaitTermination(remaining(deadline), TimeUnit.NANOSECONDS)) {
            throw new IOException("Child I/O workers did not terminate for " + process.pid());
        }
        for (var child : descendants) {
            if (child.isAlive()) {
                child.onExit().get(remaining(deadline), TimeUnit.NANOSECONDS);
            }
        }
    }

    private static byte[] capture(String label, InputStream stream, int limit) throws Exception {
        try (stream; var bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int n; (n = stream.read(buffer)) != -1;) {
                if (n > limit - bytes.size()) throw new ContractViolation(label + " exceeded " + limit + " bytes");
                bytes.write(buffer, 0, n);
            }
            return bytes.toByteArray();
        }
    }

    private static void verifyOutput(String name, Output actual, int exit, byte[] out, byte[] err)
            throws ContractViolation {
        if (exit != actual.exit()) {
            throw new ContractViolation(name + " expected exit " + exit + ", got " + actual.exit()
                    + " (stdout " + actual.stdout().length + " B, stderr " + actual.stderr().length + " B)");
        }
        compare(name + " stdout", out, actual.stdout());
        compare(name + " stderr", err, actual.stderr());
        System.out.printf("PASS %s exit=%d stdout=%d B stderr=%d B%n", name, exit, out.length, err.length);
    }

    private static void compare(String label, byte[] expected, byte[] actual) throws ContractViolation {
        int index = Arrays.mismatch(expected, actual);
        if (index >= 0) {
            throw new ContractViolation(label + " differs at byte " + index + " (expected "
                    + expected.length + " B, got " + actual.length + " B)");
        }
    }
}
