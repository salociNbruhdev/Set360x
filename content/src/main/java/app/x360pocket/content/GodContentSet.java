package app.x360pocket.content;

import java.io.IOException;
import java.io.DataInputStream;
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
        Path data = header.resolveSibling(header.getFileName() + ".data");
        if (!Files.isRegularFile(header, LinkOption.NOFOLLOW_LINKS)
                || !Files.isDirectory(data, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Falta o cabeçalho ou a pasta " + data.getFileName());
        }
        var parts = verify(new FileTreeNode(header), new FileTreeNode(data));
        try (var paths = Files.list(data)) {
            if (paths.limit(parts.size() + 1L).count() != parts.size()) {
                throw new IOException("A pasta GOD contém arquivos adicionais ou inválidos.");
            }
        }
        long size = 0;
        for (TreeNode part : parts) size = Math.addExact(size, part.length());
        return new Parts(data, parts.size(), size);
    }

    /** Confere o cabeçalho, a sequência das partes, seu tamanho e o vínculo com a primeira parte. */
    public static java.util.List<TreeNode> verify(TreeNode header, TreeNode data) throws IOException {
        byte[] bytes = new byte[StfsHeaderParser.READ_BYTES];
        try (var input = new DataInputStream(header.open())) {
            input.readFully(bytes);
        }
        StfsHeader info = StfsHeaderParser.parse(bytes, bytes.length).header();
        if (info == null || info.contentType != 0x7000 || info.hashStatus != StfsHeader.HashStatus.MATCH) {
            throw new IOException("Cabeçalho GOD ausente, truncado ou com SHA-1 inválido.");
        }
        long count = Integer.toUnsignedLong(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(0x3A0));
        if (count < 1 || count > 10_000 || data == null || !data.isDirectory()) {
            throw new IOException("Pasta de partes GOD ausente ou quantidade inválida.");
        }
        var children = new java.util.ArrayList<>(data.children());
        if (children.size() != count) throw new IOException("Quantidade de arquivos .data divergente.");
        children.sort(java.util.Comparator.comparing(TreeNode::name));
        long size = 0;
        for (int i = 0; i < children.size(); i++) {
            TreeNode part = children.get(i);
            if (!part.name().equals(partName(i)) || part.isDirectory() || part.length() < 0x1000) {
                throw new IOException("Parte GOD ausente ou truncada: " + partName(i));
            }
            size = Math.addExact(size, part.length());
        }
        long expected = Integer.toUnsignedLong(ByteBuffer.wrap(bytes).getInt(0x3A4));
        if (size / 256 != expected) throw new IOException("Tamanho das partes GOD diverge do cabeçalho.");
        try (var first = new DataInputStream(children.get(0).open())) {
            byte[] table = new byte[0x1000];
            first.readFully(table);
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(table);
            if (!Arrays.equals(digest, Arrays.copyOfRange(bytes, 0x37D, 0x391))) {
                throw new IOException("A primeira parte GOD não corresponde ao cabeçalho.");
            }
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-1 indisponível.", e);
        }
        return children;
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
