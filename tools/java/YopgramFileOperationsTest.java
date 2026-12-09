package org.telegram.messenger.plugins.extera;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Plain JVM coverage for the production helper; the runner supplies a repo-local directory. */
public final class YopgramFileOperationsTest {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            throw new IllegalArgumentException("Supply a test directory inside the repository");
        }
        Path root = Path.of(args[0]);
        testKnownHashes(root);
        testNestedExtraction(root);
        testCorruptZip(root);
        testTraversal(root);
        System.out.println("Passed SHA-256, nested ZIP extraction, corrupt ZIP and traversal checks");
    }

    private static void testKnownHashes(Path root) throws Exception {
        Path file = root.resolve("digest-input");
        Files.write(file, new byte[0]);
        equal("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                YopgramFileOperations.sha256(file.toFile()), "empty SHA-256");
        Files.write(file, "abc".getBytes(StandardCharsets.UTF_8));
        equal("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                YopgramFileOperations.sha256(file.toFile()), "abc SHA-256");

        // A standard SHA-256 test vector spanning many of the helper's buffers.
        byte[] block = new byte[1000];
        Arrays.fill(block, (byte) 'a');
        try (OutputStream output = Files.newOutputStream(file)) {
            for (int i = 0; i < 1000; i++) {
                output.write(block);
            }
        }
        equal("cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0",
                YopgramFileOperations.sha256(file.toFile()), "million-a SHA-256");
    }

    private static void testNestedExtraction(Path root) throws Exception {
        Path archive = root.resolve("nested.zip");
        byte[] binary = new byte[100003];
        for (int i = 0; i < binary.length; i++) {
            binary[i] = (byte) (i * 31);
        }
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            entry(zip, "assets/empty/", new byte[0]);
            // No directory entries for this path: extraction must create its parents.
            entry(zip, "package/data/payload.bin", binary);
            entry(zip, "package/__init__.py", "value = 42\n".getBytes(StandardCharsets.UTF_8));
            entry(zip, "empty.txt", new byte[0]);
            entry(zip, "assets/текст.txt", "archive resource\n".getBytes(StandardCharsets.UTF_8));
        }
        Path destination = root.resolve("nested-output");
        YopgramFileOperations.extractUnencryptedZip(archive.toFile(), destination.toFile());
        check(Files.isDirectory(destination.resolve("assets/empty")), "empty directory missing");
        check(Arrays.equals(binary, Files.readAllBytes(destination.resolve("package/data/payload.bin"))),
                "binary entry differs after extraction");
        equal("value = 42\n", Files.readString(destination.resolve("package/__init__.py")), "Python source");
        check(Files.size(destination.resolve("empty.txt")) == 0, "empty entry differs");
        equal("archive resource\n", Files.readString(destination.resolve("assets/текст.txt")), "Unicode resource");
    }

    private static void testCorruptZip(Path root) throws Exception {
        Path archive = root.resolve("corrupt.zip");
        Files.write(archive, "not a ZIP archive".getBytes(StandardCharsets.UTF_8));
        expectIOException(() -> YopgramFileOperations.extractUnencryptedZip(
                archive.toFile(), root.resolve("corrupt-output").toFile()), "corrupt ZIP accepted");
    }

    private static void testTraversal(Path root) throws Exception {
        Path archive = root.resolve("traversal.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            entry(zip, "../escaped.txt", "escape".getBytes(StandardCharsets.UTF_8));
        }
        expectIOException(() -> YopgramFileOperations.extractUnencryptedZip(
                archive.toFile(), root.resolve("traversal-output").toFile()), "ZIP traversal accepted");
        check(!Files.exists(root.resolve("escaped.txt")), "ZIP entry escaped the destination");
    }

    private static void entry(ZipOutputStream zip, String name, byte[] content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content);
        zip.closeEntry();
    }

    private static void expectIOException(IoAction action, String failure) throws Exception {
        try {
            action.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError(failure);
    }

    private static void equal(String expected, String actual, String label) {
        check(expected.equals(actual), label + ": expected " + expected + ", got " + actual);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private interface IoAction {
        void run() throws Exception;
    }
}
