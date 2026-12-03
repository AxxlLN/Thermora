import com.thermora.cli.BorrowedOutputStream;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

public final class DescriptorOwnershipProbe {
    public static void main(String[] args) throws Exception {
        var stdout = new BorrowedOutputStream(() -> new FileOutputStream(FileDescriptor.out));
        var stderr = new BorrowedOutputStream(() -> new FileOutputStream(FileDescriptor.err));
        stdout.flush();
        stderr.flush();
        stdout.write("first-out\n".getBytes(StandardCharsets.UTF_8));
        stderr.write("first-err\n".getBytes(StandardCharsets.UTF_8));
        stdout.close();
        stderr.close();

        if (!FileDescriptor.out.valid() || !FileDescriptor.err.valid()) {
            throw new AssertionError("Closing borrowed wrappers invalidated standard descriptors");
        }
        stdout.write("second-out\n".getBytes(StandardCharsets.UTF_8));
        stderr.write("second-err\n".getBytes(StandardCharsets.UTF_8));
        stdout.flush();
        stderr.flush();
    }
}
