package com.goodcontent.lineage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Standard-library-only verifier used by the shell supervisor and operator CLI. */
public final class PrestigeArchiveVerifier {
    /** Must match the supervisor's published archive contract name exactly. */
    static final String MANIFEST_NAME = "lineage-world-succession-and-inheritance-archive-manifest-v1.tsv";
    private static final String MANIFEST_MAGIC = "BC_PRESTIGE_ARCHIVE_V1";
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final long MAX_MANIFEST_BYTES = 64L * 1024L * 1024L;
    // A path is base64-encoded on one line. This is well above the host's file path limit.
    static final int MAX_MANIFEST_LINE_BYTES = 256 * 1024;

    private record SourceRow(Path source, String path, String prefix, long size) {}
    private record FileRow(String path, long size, String sha256) {}
    private record Manifest(String lineage, String transaction, List<FileRow> files) {}

    private PrestigeArchiveVerifier() {}

    public static void main(String[] args) {
        try {
            if (args.length == 5 && args[0].equals("manifest")) {
                generateManifest(Path.of(args[1]), Path.of(args[2]), args[3], args[4]);
            } else if (args.length == 4 && args[0].equals("verify")) {
                verify(Path.of(args[1]), null, args[2], args[3]);
            } else if (args.length == 5 && args[0].equals("verify-against")) {
                verify(Path.of(args[1]), Path.of(args[2]), args[3], args[4]);
            } else {
                throw new IllegalArgumentException("usage: PrestigeArchiveVerifier manifest WORLD OUTPUT LINEAGE TRANSACTION | "
                        + "verify ARCHIVE LINEAGE TRANSACTION | "
                        + "verify-against ARCHIVE EXTERNAL_MANIFEST LINEAGE TRANSACTION");
            }
        } catch (Exception error) {
            System.err.println("prestige archive verification failed: "
                    + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage()));
            System.exit(1);
        }
    }

    static void generateManifest(Path worldRaw, Path outputRaw, String lineage, String transaction) throws Exception {
        generateManifest(worldRaw, outputRaw, lineage, transaction, MAX_MANIFEST_BYTES);
    }

    static void generateManifest(Path worldRaw, Path outputRaw, String lineage, String transaction, long byteLimit) throws Exception {
        if (byteLimit < 0 || byteLimit > MAX_MANIFEST_BYTES) throw new IllegalArgumentException("invalid manifest byte budget");
        validateId("lineage", lineage);
        validateId("transaction", transaction);
        Path worldPath = worldRaw.toAbsolutePath().normalize();
        Path output = outputRaw.toAbsolutePath().normalize();
        if (!Files.isDirectory(worldPath, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(worldPath)) {
            throw new IllegalArgumentException("world is not a directory: " + worldPath);
        }
        Path parent = output.getParent();
        if (parent == null || !Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(parent)) {
            throw new IllegalArgumentException("manifest output parent is not a directory: " + parent);
        }
        // An ancestor (not just the final component) may be a symlink. Check the actual
        // directories and then use those paths for both the source walk and the output move.
        Path world = worldPath.toRealPath();
        parent = parent.toRealPath();
        if (parent.startsWith(world)) {
            throw new IllegalArgumentException("manifest output must be outside the source world: " + output);
        }
        output = parent.resolve(output.getFileName());
        requireRegular(world.resolve("level.dat"), "world level.dat");
        if (Files.isSymbolicLink(output)) {
            throw new IllegalArgumentException("manifest output must not be a symbolic link: " + output);
        }

        String headerPrefix = MANIFEST_MAGIC + "\nlineage\t" + lineage + "\ntransaction\t" + transaction + "\nfile_count\t";
        List<SourceRow> files = new ArrayList<>();
        long rowBytes = 0;
        try (var paths = Files.walk(world)) {
            var iterator = paths.iterator();
            while (iterator.hasNext()) {
                Path path = iterator.next();
                var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (attributes.isDirectory()) continue;
                if (!attributes.isRegularFile()) {
                    throw new IllegalArgumentException("symbolic links and special files are forbidden in a world archive: " + world.relativize(path));
                }
                String relative = relativePath(world, path);
                String encoded = Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(relative.getBytes(StandardCharsets.UTF_8));
                String prefix = "file\t" + encoded + "\t" + attributes.size() + "\t";
                int lineBytes = prefix.length() + 64; // ASCII fields; SHA-256 hex is fixed-width.
                if (lineBytes > MAX_MANIFEST_LINE_BYTES) throw new IllegalArgumentException("archive manifest line exceeds size limit");
                rowBytes += lineBytes + 1L;
                if (rowBytes + headerPrefix.length() + Integer.toString(files.size() + 1).length() + 1L > byteLimit) {
                    throw new IllegalArgumentException("archive manifest exceeds size limit");
                }
                files.add(new SourceRow(path, relative, prefix, attributes.size()));
            }
        }
        if (files.stream().noneMatch(file -> file.path().equals("level.dat"))) throw new IOException("archive manifest lacks level.dat");
        files.sort(java.util.Comparator.comparing(SourceRow::path));

        Path temporary = Files.createTempFile(parent, output.getFileName() + ".", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                writer.write(headerPrefix + files.size() + '\n');
                for (SourceRow file : files) {
                    writer.write(file.prefix());
                    writer.write(sha256(Files.newInputStream(file.source(), LinkOption.NOFOLLOW_LINKS), file.size(), file.path()));
                    writer.write('\n');
                }
            }
            try {
                Files.move(temporary, output, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, output, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
        System.out.println("ok - prestige archive manifest generated files=" + files.size()
                + " lineage=" + lineage + " transaction=" + transaction + " output=" + output);
    }

    private static String relativePath(Path world, Path file) {
        String relative = world.relativize(file).toString().replace(file.getFileSystem().getSeparator(), "/");
        validateRelativePath(relative);
        if (!world.resolve(relative).equals(file)) throw new IllegalArgumentException("non-round-trippable source path: " + relative);
        return relative;
    }

    static void verify(Path archiveRaw, Path externalRaw, String expectedLineage,
                               String expectedTransaction) throws Exception {
        validateId("lineage", expectedLineage);
        validateId("transaction", expectedTransaction);
        Path archive = archiveRaw.toAbsolutePath().normalize();
        requireRegular(archive, "archive");
        byte[] external = null;
        if (externalRaw != null) {
            Path path = externalRaw.toAbsolutePath().normalize();
            requireRegular(path, "external manifest");
            external = readBounded(Files.newInputStream(path), MAX_MANIFEST_BYTES);
        }

        Manifest manifest;
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            ZipEntry manifestEntry = exactEntry(zip, MANIFEST_NAME);
            if (manifestEntry == null) throw new IllegalArgumentException("archive manifest is missing");
            if (manifestEntry.getSize() < 0 || manifestEntry.getSize() > MAX_MANIFEST_BYTES) {
                throw new IllegalArgumentException("archive manifest is oversized");
            }
            byte[] embedded = readBounded(zip.getInputStream(manifestEntry), manifestEntry.getSize());
            if (embedded.length != manifestEntry.getSize()) throw new IOException("ZIP size mismatch for archive manifest");
            if (external != null && !MessageDigest.isEqual(embedded, external)) {
                throw new IllegalArgumentException("archive manifest differs from staged source manifest");
            }
            manifest = parseManifest(embedded);
            if (!manifest.lineage().equals(expectedLineage)) throw new IllegalArgumentException("archive lineage mismatch");
            if (!manifest.transaction().equals(expectedTransaction)) throw new IllegalArgumentException("archive transaction mismatch");

            // Each expected exact path is unique by the manifest parser. Exact membership plus
            // central-directory cardinality excludes extra paths and duplicate ZIP entries without
            // allocating another full inventory. Check the complete table before inflating files.
            if (zip.size() != 1L + manifest.files().size()) throw new IllegalArgumentException("ZIP entries do not exactly match the manifest");
            for (FileRow file : manifest.files()) {
                ZipEntry entry = exactEntry(zip, "world/" + file.path());
                if (entry == null) throw new IllegalArgumentException("ZIP entry is missing: " + file.path());
                if (entry.getSize() != file.size()) throw new IllegalArgumentException("ZIP size mismatch for " + file.path());
            }
            for (FileRow file : manifest.files()) {
                ZipEntry entry = exactEntry(zip, "world/" + file.path());
                String digest = sha256(zip.getInputStream(entry), file.size(), file.path());
                if (!digest.equals(file.sha256())) throw new IllegalArgumentException("SHA-256 mismatch for " + file.path());
            }
        }
        long size = Files.size(archive);
        System.out.println("ok - prestige archive v1 verified files=" + manifest.files().size()
                + " sha256=" + sha256(Files.newInputStream(archive), size, archive.toString())
                + " lineage=" + expectedLineage + " transaction=" + expectedTransaction);
    }

    private static ZipEntry exactEntry(ZipFile zip, String name) {
        ZipEntry entry = zip.getEntry(name);
        // ZipFile can match a directory with an implicit trailing slash.
        return entry != null && !entry.isDirectory() && entry.getName().equals(name) ? entry : null;
    }

    static void validateManifest(byte[] raw) {
        parseManifest(raw);
    }

    private static Manifest parseManifest(byte[] raw) {
        if (raw.length > MAX_MANIFEST_BYTES) throw new IllegalArgumentException("archive manifest exceeds size limit");
        var lines = new ManifestLines(raw);
        if (!lines.next().equals(MANIFEST_MAGIC)) throw new IllegalArgumentException("unsupported archive manifest version");
        String lineage = field(lines.next(), "lineage");
        String transaction = field(lines.next(), "transaction");
        validateId("lineage", lineage);
        validateId("transaction", transaction);
        int count;
        try { count = Integer.parseInt(field(lines.next(), "file_count")); }
        catch (NumberFormatException error) { throw new IllegalArgumentException("manifest file_count is invalid", error); }
        if (count < 1) throw new IllegalArgumentException("manifest file_count does not match rows");
        List<FileRow> files = new ArrayList<>();
        String previous = null;
        for (int index = 0; index < count; index++) {
            if (!lines.hasNext()) throw new IllegalArgumentException("manifest file_count does not match rows");
            String[] parts = lines.next().split("\\t", 5);
            if (parts.length != 4 || !parts[0].equals("file")) throw new IllegalArgumentException("invalid manifest file row");
            String path = decodePath(parts[1]);
            if (path.equals(previous)) throw new IllegalArgumentException("duplicate manifest path: " + path);
            if (previous != null && previous.compareTo(path) > 0) throw new IllegalArgumentException("manifest paths are not sorted");
            previous = path;
            long size;
            try { size = Long.parseLong(parts[2]); }
            catch (NumberFormatException error) { throw new IllegalArgumentException("invalid manifest size for " + path, error); }
            if (size < 0 || !SHA256.matcher(parts[3]).matches()) throw new IllegalArgumentException("invalid manifest metadata for " + path);
            files.add(new FileRow(path, size, parts[3]));
        }
        if (lines.hasNext()) throw new IllegalArgumentException("manifest file_count does not match rows");
        for (int index = 0; index < files.size(); index++) {
            String path = files.get(index).path();
            String prefix = path + "/";
            int low = index + 1, high = files.size();
            // A sibling like a.dat can sort between file a and its descendants a/child.
            while (low < high) {
                int mid = low + ((high - low) >>> 1);
                if (files.get(mid).path().compareTo(prefix) < 0) low = mid + 1;
                else high = mid;
            }
            if (low < files.size() && files.get(low).path().startsWith(prefix)) {
                throw new IllegalArgumentException("archive path is both a file and a parent: " + path);
            }
        }
        if (files.stream().noneMatch(file -> file.path().equals("level.dat"))) {
            throw new IllegalArgumentException("archive manifest lacks level.dat");
        }
        return new Manifest(lineage, transaction, List.copyOf(files));
    }

    private static final class ManifestLines {
        private final byte[] raw;
        private final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder();
        private int offset;

        ManifestLines(byte[] raw) { this.raw = raw; }
        boolean hasNext() { return offset < raw.length; }

        String next() {
            int start = offset;
            while (offset < raw.length && raw[offset] != '\n') {
                if (offset - start == MAX_MANIFEST_LINE_BYTES) {
                    throw new IllegalArgumentException("archive manifest line exceeds size limit");
                }
                offset++;
            }
            if (!hasNext()) throw new IllegalArgumentException("archive manifest is truncated");
            int length = offset++ - start;
            try {
                return decoder.decode(ByteBuffer.wrap(raw, start, length)).toString();
            } catch (CharacterCodingException error) {
                throw new IllegalArgumentException("archive manifest is not valid UTF-8", error);
            }
        }
    }

    private static String decodePath(String encoded) {
        if (encoded.isEmpty()) throw new IllegalArgumentException("blank manifest path encoding");
        byte[] bytes;
        try { bytes = Base64.getUrlDecoder().decode(encoded); }
        catch (IllegalArgumentException error) { throw new IllegalArgumentException("non-canonical manifest path encoding", error); }
        String decoded = new String(bytes, StandardCharsets.UTF_8);
        if (!Base64.getUrlEncoder().withoutPadding().encodeToString(decoded.getBytes(StandardCharsets.UTF_8)).equals(encoded)) {
            throw new IllegalArgumentException("non-canonical manifest path encoding");
        }
        validateRelativePath(decoded);
        return decoded;
    }

    private static void validateRelativePath(String path) {
        if (path.isBlank() || path.startsWith("/") || path.contains("\\") || path.contains("\n")
                || path.contains("\r") || path.contains("\t") || path.indexOf(0) >= 0) {
            throw new IllegalArgumentException("unsafe archive path: " + path);
        }
        for (String segment : path.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("unsafe archive path segment: " + path);
            }
        }
    }

    private static String field(String line, String key) {
        String prefix = key + "\t";
        if (!line.startsWith(prefix) || line.indexOf('\t', prefix.length()) >= 0 || line.length() == prefix.length()) {
            throw new IllegalArgumentException("invalid " + key + " manifest field");
        }
        return line.substring(prefix.length());
    }

    private static void validateId(String label, String value) {
        if (!ID.matcher(value).matches()) throw new IllegalArgumentException(label + " ID is invalid");
    }

    private static void requireRegular(Path path, String label) {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path)) {
            throw new IllegalArgumentException(label + " is not a regular file: " + path);
        }
    }

    private static byte[] readBounded(InputStream input, long maximum) throws IOException {
        try (input) {
            byte[] buffer = new byte[8192];
            java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
            long total = 0;
            int read;
            while ((read = input.read(buffer)) >= 0) {
                total += read;
                if (total > maximum) throw new IOException("archive manifest exceeds size limit");
                if (read > 0) output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
    }

    static String sha256(InputStream input, long expectedSize, String label) throws Exception {
        try (input) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            long remaining = expectedSize;
            while (remaining > 0) {
                int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (read < 0) break;
                digest.update(buffer, 0, read);
                remaining -= read;
            }
            if (remaining != 0 || input.read() != -1) throw new IOException("stream size mismatch for " + label);
            return HexFormat.of().formatHex(digest.digest());
        }
    }
}
