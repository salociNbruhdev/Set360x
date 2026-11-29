package app.x360pocket.content;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/** Local transfer of an SVOD header and its adjacent .data directory. */
public final class GodContentSet {
    private GodContentSet() {}

    public static void verify(Path header) throws IOException {
        inspect(header);
    }

    private record Parts(Path directory, int count, long size) {}

    private static Parts inspect(Path header) throws IOException {
        byte[] bytes;
        try (var input = Files.newInputStream(header, LinkOption.NOFOLLOW_LINKS)) {
            bytes = input.readNBytes(StfsHeaderParser.READ_BYTES);
        }
        var parsed = StfsHeaderParser.parse(bytes, bytes.length);
        StfsHeader info = parsed.header();
        if (info == null || info.contentType != 0x7000 || info.hashStatus != StfsHeader.HashStatus.MATCH) {
            throw new IOException("Cabeçalho GOD ausente, truncado ou com SHA-1 inválido.");
        }
        long count = Integer.toUnsignedLong(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(0x3A0));
        if (count < 1 || count > 10_000) throw new IOException("Quantidade de partes GOD inválida.");
        Path data = header.resolveSibling(header.getFileName() + ".data");
        if (!Files.isDirectory(data, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Falta a pasta " + data.getFileName());
        long size = 0;
        try (var children = Files.list(data)) {
            if (children.limit(count + 1).count() != count) throw new IOException("Quantidade de arquivos .data divergente.");
        }
        for (int i = 0; i < count; i++) {
            Path part = data.resolve(partName(i));
            if (!Files.isRegularFile(part, LinkOption.NOFOLLOW_LINKS) || Files.size(part) < 0x1000) {
                throw new IOException("Parte GOD ausente ou truncada: " + part.getFileName());
            }
            size = Math.addExact(size, Files.size(part));
        }
        long expected = Integer.toUnsignedLong(ByteBuffer.wrap(bytes).getInt(0x3A4));
        if (size / 256 != expected) throw new IOException("Tamanho das partes GOD diverge do cabeçalho.");
        try (var first = Files.newInputStream(data.resolve(partName(0)), LinkOption.NOFOLLOW_LINKS)) {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(first.readNBytes(0x1000));
            if (!Arrays.equals(digest, Arrays.copyOfRange(bytes, 0x37D, 0x391))) {
                throw new IOException("A primeira parte GOD não corresponde ao cabeçalho.");
            }
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-1 indisponível.", e);
        }
        return new Parts(data, (int) count, size);
    }

    public static void copy(Path header, Path root, String relative, CopyProgress progress) throws IOException {
        ContentCopier.validate(relative);
        CopyProgress monitor = progress == null ? CopyProgress.NONE : progress;
        Parts parts = inspect(header);
        Path target = root.resolve(relative);
        Path targetData = target.resolveSibling(target.getFileName() + ".data");
        DirectoryContentSink destination = new DirectoryContentSink(root);
        if (destination.exists(relative) || destination.exists(relative + ".data")) {
            throw new IOException("Já existe um cabeçalho ou pasta .data no destino.");
        }
        int slash = relative.lastIndexOf('/');
        if (slash >= 0) destination.ensureDirectory(relative.substring(0, slash));
        try (var stage = new Staging(target.getParent())) {
            Path data = Files.createDirectory(stage.path.resolve(targetData.getFileName()));
            long headerSize = Files.size(header);
            long total = Math.addExact(parts.size, headerSize);
            long done = 0;
            for (int i = 0; i < parts.count; i++) {
                String name = partName(i);
                Path file = parts.directory.resolve(name);
                long size = Files.size(file);
                copyFile(file, size, data, name, offsetProgress(monitor, done, total));
                done += size;
            }
            String name = target.getFileName().toString();
            copyFile(header, headerSize, stage.path, name, offsetProgress(monitor, done, total));
            Path stagedHeader = stage.path.resolve(name);
            inspect(stagedHeader);
            if (monitor.isCancelled()) throw new IOException("Cópia GOD cancelada.");
            Files.move(data, targetData);
            try {
                Files.move(stagedHeader, target);
            } catch (IOException e) {
                try { removeTree(targetData); } catch (IOException cleanup) { e.addSuppressed(cleanup); }
                throw e;
            }
        }
    }

    private static void copyFile(Path source, long size, Path destination, String name, CopyProgress p) throws IOException {
        try (var input = Files.newInputStream(source, LinkOption.NOFOLLOW_LINKS)) {
            ContentCopier.copy(input, size, new DirectoryContentSink(destination), name, p);
        }
    }

    private static CopyProgress offsetProgress(CopyProgress p, long done, long total) {
        return new CopyProgress() {
            @Override public void onBytes(long bytes, long ignored) { p.onBytes(done + bytes, total); }
            @Override public boolean isCancelled() { return p.isCancelled(); }
        };
    }

    private static String partName(int index) { return String.format(Locale.ROOT, "Data%04d", index); }

    private static void removeTree(Path root) throws IOException {
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList())) {
                Files.delete(path);
            }
        }
    }

    private static final class Staging implements AutoCloseable {
        final Path path;
        Staging(Path parent) throws IOException { path = Files.createTempDirectory(parent, ".set360x-content-"); }
        @Override public void close() throws IOException { removeTree(path); }
    }
}
