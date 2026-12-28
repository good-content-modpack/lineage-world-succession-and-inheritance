package com.goodcontent.lineage;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;

/** One publication policy for Lineage-owned control/receipt files. */
public final class DurableControlFile {
    private DurableControlFile() {}

    @FunctionalInterface
    interface DirectoryOpener { DirectoryBarrier open(Path path) throws IOException; }
    interface DirectoryBarrier extends AutoCloseable {
        void force() throws IOException;
        @Override void close() throws IOException;
    }

    public static final class DurabilityUnconfirmed extends IOException {
        DurabilityUnconfirmed(Path file, IOException cause) {
            super(file.getFileName() + " was installed, but its durability is unconfirmed; no transition was authorized", cause);
        }
    }

    public static void replace(Path file, byte[] bytes) throws IOException {
        replace(file, bytes, DurableControlFile::openDirectory);
    }

    /** Forced file and atomic replacement only. Never use this as authorization for a durable receipt. */
    public static void replaceOrdinarySave(Path file, byte[] bytes) throws IOException {
        replace(file, bytes, parent -> new DirectoryBarrier() {
            public void force() {}
            public void close() {}
        });
    }

    public static void requireDirectoryBarrier(Path path) throws IOException {
        Files.createDirectories(path);
        try (DirectoryBarrier directory = openDirectory(path)) { directory.force(); }
        catch (UnsupportedOperationException failure) { throw new IOException("Durable receipt directory barrier is unsupported: " + path, failure); }
    }

    static void replace(Path file, byte[] bytes, DirectoryOpener directories) throws IOException {
        Path target = file.toAbsolutePath();
        Path parent = target.getParent();
        Files.createDirectories(parent);
        PrestigeContracts.regularFileOrAbsent(target);
        Path partial = null;
        boolean installed = false;
        try (DirectoryBarrier directory = directories.open(parent)) {
            // Refuse providers that cannot promise durable publication before touching the destination.
            directory.force();
            partial = Files.createTempFile(parent, "." + target.getFileName() + ".", ".partial");
            Files.write(partial, bytes);
            try (FileChannel channel = FileChannel.open(partial, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                channel.force(true);
            }
            try {
                Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException error) {
                throw new IOException("Contract filesystem does not support atomic publication", error);
            }
            installed = true;
            directory.force();
        } catch (IOException | UnsupportedOperationException failure) {
            IOException error = failure instanceof IOException io ? io : new IOException("Durability barrier unsupported", failure);
            if (!installed) {
                if (partial != null) {
                    try { Files.deleteIfExists(partial); }
                    catch (IOException cleanup) { error.addSuppressed(cleanup); }
                }
                throw error;
            }
            // Reconcile only the exact installed bytes and only after a successful fresh barrier.
            // A visible rename alone must never become durable authorization.
            try { confirm(target, bytes, directories); }
            catch (IOException | UnsupportedOperationException recovery) {
                error.addSuppressed(recovery);
                throw new DurabilityUnconfirmed(target, error);
            }
        }
    }

    public static void confirm(Path file, byte[] expected) throws IOException {
        confirm(file.toAbsolutePath(), expected, DurableControlFile::openDirectory);
    }

    private static void confirm(Path file, byte[] expected, DirectoryOpener directories) throws IOException {
        if (!PrestigeContracts.regularFileOrAbsent(file)) throw new IOException("Missing installed contract: " + file.getFileName());
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] actual = input.readNBytes(expected.length);
            if (!Arrays.equals(actual, expected) || input.read() != -1) throw new IOException("Installed contract bytes changed: " + file.getFileName());
        }
        try (DirectoryBarrier directory = directories.open(file.getParent())) { directory.force(); }
    }

    static void delete(Path path) throws IOException {
        Path parent = path.toAbsolutePath().getParent();
        if (!PrestigeContracts.regularFileOrAbsent(path) && Files.notExists(parent, LinkOption.NOFOLLOW_LINKS)) return;
        try (DirectoryBarrier directory = openDirectory(parent)) {
            directory.force();
            Files.deleteIfExists(path);
            // A prior attempt may have unlinked this file but failed its post-unlink barrier.
            directory.force();
        }
    }

    private static DirectoryBarrier openDirectory(Path parent) throws IOException {
        FileChannel directory = FileChannel.open(parent, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        return new DirectoryBarrier() {
            public void force() throws IOException { directory.force(true); }
            public void close() throws IOException { directory.close(); }
        };
    }
}
