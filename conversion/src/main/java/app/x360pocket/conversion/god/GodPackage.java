package app.x360pocket.conversion.god;

import app.x360pocket.conversion.xdvdfs.ProgressListener;
import app.x360pocket.conversion.xdvdfs.RandomAccessSource;
import app.x360pocket.conversion.xdvdfs.XdvdfsEntry;
import app.x360pocket.conversion.xdvdfs.XdvdfsImage;
import java.io.IOException;
import java.io.DataInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/** Builds the LIVE/SVOD package layout used by iso2god-rs. The template is MIT-licensed. */
public final class GodPackage {
    private static final int XEX2 = 0x58455832;
    private static final int EXECUTION_ID = 0x00040006;
    private static final int HEADER_LENGTH = 0xB000;
    public static final String CONTENT_TYPE = "00007000";

    public record Execution(int mediaId, int titleId, byte platform, byte executableType,
                            byte discNumber, byte discCount) {
        public String titleHex() { return String.format(Locale.ROOT, "%08X", titleId); }
        public String mediaHex() { return String.format(Locale.ROOT, "%08X", mediaId); }
    }

    public record Result(Path header, Path data, Execution execution, GodConverter.Outcome volume) {}

    private GodPackage() {}

    /** Tamanho exato da saída GOD para o volume inteiro, incluindo o cabeçalho. */
    public static long requiredBytes(RandomAccessSource source) throws IOException {
        long bytes = source.length() - XdvdfsImage.open(source).layout().offset();
        if (bytes <= 0) throw new IOException("Volume de dados vazio.");
        long blocks = GodWriter.blockCount(bytes);
        if (blocks > 0xFFFFFF) throw new IOException("Pacote grande demais para o cabeçalho SVOD.");
        long fullParts = blocks / GodWriter.BLOCKS_PER_PART;
        long lastBlocks = blocks % GodWriter.BLOCKS_PER_PART;
        return HEADER_LENGTH + fullParts * GodWriter.partFileSize(GodWriter.BLOCKS_PER_PART)
                + (lastBlocks == 0 ? 0 : GodWriter.partFileSize(lastBlocks));
    }

    public static Result write(RandomAccessSource source, Path output, String displayName, boolean trim,
                               ProgressListener progress) throws IOException {
        ProgressListener listener = progress == null ? ProgressListener.NONE : progress;
        listener.onStage(ProgressListener.Stage.ANALYZING);
        XdvdfsImage image = XdvdfsImage.open(source);
        var entries = image.listEntries();
        XdvdfsEntry xex = entries.stream().filter(e -> !e.isDirectory() && e.path().equalsIgnoreCase("default.xex"))
                .findFirst().orElseThrow(() -> new IOException("default.xex ausente na raiz da ISO."));
        Execution execution = execution(image, xex);
        checkCancelled(listener);
        Path root = directory(output.toAbsolutePath().normalize());
        Path content = childDirectory(childDirectory(root, execution.titleHex()), CONTENT_TYPE);
        Path header = content.resolve(execution.mediaHex());
        Path data = content.resolve(execution.mediaHex() + ".data");
        if (existingChild(content, header.getFileName().toString()) != null
                || existingChild(content, data.getFileName().toString()) != null) {
            throw new IOException("Já existe um pacote ou pasta de dados para esse Media ID em " + content);
        }
        try (var staging = new Staging(content)) {
            Path stagedData = staging.path.resolve("data");
            var outcome = GodConverter.convertVolume(source, image, entries, new DirectoryPartStore(stagedData),
                    trim, listener, true);
            byte[] metadata = header(execution, displayName, outcome.result());
            Path stagedHeader = Files.write(staging.path.resolve("header"), metadata);
            if (!Arrays.equals(metadata, Files.readAllBytes(stagedHeader))) {
                throw new IOException("Falha na conferência do cabeçalho GOD gravado.");
            }
            checkCancelled(listener);
            Files.move(stagedData, data);
            try {
                Files.move(stagedHeader, header);
            } catch (IOException e) {
                try { removeTree(data); } catch (IOException cleanup) { e.addSuppressed(cleanup); }
                throw e;
            }
            return new Result(header, data, execution, outcome);
        }
    }

    private static Execution execution(XdvdfsImage image, XdvdfsEntry xex) throws IOException {
        ByteBuffer prefix = read(image, xex, 0, 24);
        if (prefix.getInt() != XEX2) throw new IOException("default.xex não tem assinatura XEX2.");
        long count = Integer.toUnsignedLong(prefix.getInt(20));
        if (count > 8192 || 24 + count * 8 > xex.size()) throw new IOException("Tabela XEX2 inválida.");
        ByteBuffer table = read(image, xex, 24, (int) count * 8);
        long found = -1;
        while (table.hasRemaining()) {
            int key = table.getInt();
            long offset = Integer.toUnsignedLong(table.getInt());
            if (key == EXECUTION_ID) {
                if (found >= 0 || offset < 24 + count * 8) throw new IOException("Execution ID XEX2 inválido.");
                found = offset;
            }
        }
        if (found < 0) throw new IOException("Execution ID ausente no default.xex.");
        ByteBuffer id = read(image, xex, found, 24);
        Execution result = new Execution(id.getInt(0), id.getInt(12), id.get(16), id.get(17), id.get(18), id.get(19));
        if (result.titleId == 0) throw new IOException("Title ID vazio no default.xex.");
        return result;
    }

    private static ByteBuffer read(XdvdfsImage image, XdvdfsEntry entry, long start, int length) throws IOException {
        if (start > entry.size() - length) throw new IOException("default.xex truncado.");
        byte[] bytes = new byte[length];
        image.readFileData(entry, start, bytes, length);
        return ByteBuffer.wrap(bytes);
    }

    private static byte[] header(Execution execution, String name, GodResult result) throws IOException {
        byte[] bytes;
        try (var in = GodPackage.class.getResourceAsStream("empty_live.bin")) {
            if (in == null) throw new IOException("Modelo LIVE indisponível.");
            bytes = new byte[HEADER_LENGTH];
            new DataInputStream(in).readFully(bytes);
            if (in.read() >= 0) throw new IOException("Modelo LIVE inválido.");
        }
        long size = 0;
        for (int i = 0; i < result.partCount(); i++) size += result.partSize(i);
        if (result.blockCount() > 0xFFFFFF || size / 256 > 0xFFFFFFFFL) {
            throw new IOException("Pacote grande demais para o cabeçalho SVOD.");
        }
        var fields = ByteBuffer.wrap(bytes);
        fields.putInt(0x344, 0x7000);
        fields.putInt(0x354, execution.mediaId);
        fields.putInt(0x360, execution.titleId);
        fields.put(0x364, execution.platform).put(0x365, execution.executableType)
                .put(0x366, execution.discNumber).put(0x367, execution.discCount);
        int blocks = (int) result.blockCount();
        fields.put(0x392, (byte) (blocks >>> 16)).putShort(0x393, (short) blocks).putShort(0x395, (short) 0);
        fields.order(ByteOrder.LITTLE_ENDIAN).putInt(0x3A0, result.partCount());
        fields.order(ByteOrder.BIG_ENDIAN).putInt(0x3A4, (int) (size / 256));
        System.arraycopy(result.rootMhtDigest(), 0, bytes, 0x37D, 20);
        String title = name == null ? "" : stripName(name);
        if (title.isEmpty()) title = execution.titleHex();
        title = title.replace("\0", "");
        int end = Math.min(title.length(), 63);
        if (end > 0 && Character.isHighSurrogate(title.charAt(end - 1))) end--;
        byte[] encoded = title.substring(0, end).getBytes(StandardCharsets.UTF_16BE);
        Arrays.fill(bytes, 0x411, 0x491, (byte) 0);
        Arrays.fill(bytes, 0x1691, 0x1711, (byte) 0);
        System.arraycopy(encoded, 0, bytes, 0x411, encoded.length);
        System.arraycopy(encoded, 0, bytes, 0x1691, encoded.length);
        bytes[0x35B] = bytes[0x35F] = bytes[0x391] = 0;
        System.arraycopy(HashList.sha1(bytes, 0x344, HEADER_LENGTH - 0x344), 0, bytes, 0x32C, 20);
        return bytes;
    }

    private static String stripName(String name) {
        int start = 0;
        int end = name.length();
        while (start < end && Character.isWhitespace(name.charAt(start))) start++;
        while (end > start && Character.isWhitespace(name.charAt(end - 1))) end--;
        return name.substring(start, end);
    }

    private static Path directory(Path path) throws IOException {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(path);
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Pasta inválida: " + path);
        return path;
    }

    private static Path childDirectory(Path parent, String name) throws IOException {
        Path existing = existingChild(parent, name);
        return directory(existing == null ? parent.resolve(name) : existing);
    }

    private static Path existingChild(Path parent, String name) throws IOException {
        Path result = null;
        try (var paths = Files.newDirectoryStream(parent, p -> p.getFileName().toString().equalsIgnoreCase(name))) {
            for (Path path : paths) {
                if (result != null) throw new IOException("Nomes equivalentes em " + parent + ": " + name);
                result = path;
            }
        }
        return result;
    }

    private static void checkCancelled(ProgressListener progress) throws IOException {
        if (progress.isCancelled()) throw new IOException("Conversão GOD cancelada.");
    }

    private static void removeTree(Path root) throws IOException {
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList())) {
                Files.delete(path);
            }
        }
    }

    private static final class Staging implements AutoCloseable {
        final Path path;
        Staging(Path parent) throws IOException { path = Files.createTempDirectory(parent, ".set360x-god-"); }
        @Override public void close() throws IOException { removeTree(path); }
    }
}
