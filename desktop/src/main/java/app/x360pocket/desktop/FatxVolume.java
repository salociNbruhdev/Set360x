package app.x360pocket.desktop;

import app.x360pocket.conversion.xdvdfs.FileChannelSource;
import app.x360pocket.transfer.PathUtil;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Read-only FATX/XTAF access. Disk offsets follow the Free60 FATX documentation. */
final class FatxVolume implements AutoCloseable {
    record Partition(String name, long offset, long length) {
        @Override public String toString() { return name + " (0x" + Long.toHexString(offset) + ")"; }
    }

    record Entry(String name, boolean folder, long cluster, long length) {
        @Override public String toString() { return folder ? name + "/" : name + "   ·   " + length + " bytes"; }
    }

    private static final int HEADER_SIZE = 0x1000;
    private static final int ENTRY_SIZE = 64;
    private static final int XTAF = 0x58544146;
    private static final int FATX = 0x46415458;
    private static final int ENTRY_LIMIT = 100_000;
    static final long X360_DATA = 0x130EB0000L;

    private final FileChannelSource input;
    private final ByteOrder endian;
    private final int clusterBytes;
    private final int fatWidth;
    private final long lastCluster;
    private final long fatStart;
    private final long dataStart;
    private final long root;

    static List<Partition> discover(Path path) throws IOException {
        long size = size(path);
        List<Partition> candidates = List.of(
                new Partition("Partição avulsa", 0, size),
                new Partition("Dados do Xbox 360", X360_DATA, size - X360_DATA),
                new Partition("Compatibilidade Xbox", 0x120EB0000L, 0x10000000L),
                new Partition("Unidade de memória", 0x7FF000, size - 0x7FF000));
        var result = new ArrayList<Partition>();
        try (var source = FileChannelSource.open(path)) {
            for (Partition part : candidates) {
                if (part.length < HEADER_SIZE * 2L || part.offset > size - part.length) continue;
                byte[] magic = new byte[4];
                source.readFully(part.offset, magic, 0, magic.length);
                int value = ByteBuffer.wrap(magic).getInt();
                if (value == XTAF || value == FATX) {
                    result.add(part);
                    if (part.offset == 0) break; // standalone image, or a device already exposing the partition
                }
            }
        }
        if (result.isEmpty()) throw new IOException("Nenhuma partição FATX/XTAF encontrada nos offsets suportados.");
        return List.copyOf(result);
    }

    private static long size(Path path) throws IOException {
        if (Files.isRegularFile(path)) return Files.size(path);
        if (path.startsWith("/dev") && ((int) Files.getAttribute(path, "unix:mode") & 0170000) == 0060000) {
            Path sectors = Path.of("/sys/class/block").resolve(path.getFileName()).resolve("size");
            try {
                return Math.multiplyExact(Long.parseLong(Files.readString(sectors).trim()), 512);
            } catch (ArithmeticException | NumberFormatException badSize) {
                throw new IOException("Tamanho do dispositivo inválido.", badSize);
            }
        }
        throw new IOException("Escolha um arquivo de imagem ou um dispositivo de bloco do Linux.");
    }

    FatxVolume(Path path, Partition partition) throws IOException {
        long bytes = size(path);
        if (partition.offset < 0 || partition.length < HEADER_SIZE * 2L || partition.offset > bytes - partition.length) {
            throw new IOException("Partição fora dos limites da origem.");
        }
        input = FileChannelSource.open(path);
        try {
            var header = read(partition.offset, 16, ByteOrder.BIG_ENDIAN);
            int magic = header.getInt();
            if (magic != XTAF && magic != FATX) throw new IOException("Assinatura FATX inválida.");
            endian = magic == XTAF ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN;
            header.order(endian);
            int sectors = header.getInt(8);
            if (sectors < 1 || sectors > 2048 || (sectors & (sectors - 1)) != 0) {
                throw new IOException("Tamanho de cluster FATX inválido.");
            }
            clusterBytes = sectors * 512;
            long approximate = partition.length / clusterBytes;
            fatWidth = approximate < 0xFFF0 ? 2 : 4;
            long tableSize = Math.multiplyExact(approximate / (HEADER_SIZE / fatWidth) + 1, HEADER_SIZE);
            lastCluster = (partition.length - HEADER_SIZE - tableSize) / clusterBytes;
            fatStart = partition.offset + HEADER_SIZE;
            dataStart = fatStart + tableSize;
            root = Integer.toUnsignedLong(header.getInt(12));
            checkCluster(root);
        } catch (IOException | RuntimeException e) {
            try { input.close(); } catch (IOException cleanup) { e.addSuppressed(cleanup); }
            throw e;
        }
    }

    long root() { return root; }

    List<Entry> list(long start) throws IOException {
        var output = new ArrayList<Entry>();
        var visited = new HashSet<Long>();
        var names = new HashSet<String>();
        long cluster = start;
        while (cluster != 0) {
            if (!visited.add(cluster) || visited.size() > ENTRY_LIMIT) throw corrupt("ciclo de diretório");
            var directory = read(clusterOffset(cluster), clusterBytes, endian);
            for (int pos = 0; pos < clusterBytes; pos += ENTRY_SIZE) {
                int length = Byte.toUnsignedInt(directory.get(pos));
                if (length == 0xFF) return sorted(output);
                if (length == 0xE5 || length == 0) continue;
                if (length > 42 || output.size() >= ENTRY_LIMIT) throw corrupt("entrada de diretório inválida");
                String name = new String(directory.array(), pos + 2, length, StandardCharsets.ISO_8859_1);
                PathUtil.validateName(name);
                if (!names.add(name.toLowerCase(Locale.ROOT))) throw corrupt("nome duplicado: " + name);
                int attributes = Byte.toUnsignedInt(directory.get(pos + 1));
                boolean folder = (attributes & 0x10) != 0;
                long first = Integer.toUnsignedLong(directory.getInt(pos + 0x2C));
                long size = Integer.toUnsignedLong(directory.getInt(pos + 0x30));
                if (folder || size > 0) checkCluster(first);
                output.add(new Entry(name, folder, first, size));
            }
            cluster = next(cluster);
        }
        return sorted(output);
    }

    private static List<Entry> sorted(List<Entry> list) {
        list.sort(Comparator.comparing(Entry::folder).reversed().thenComparing(Entry::name, String.CASE_INSENSITIVE_ORDER));
        return list;
    }

    InputStream open(Entry entry) throws IOException {
        if (entry.folder) throw new IOException("A entrada é uma pasta.");
        if (entry.length > lastCluster * clusterBytes) throw corrupt("arquivo maior que o volume");
        return new InputStream() {
            final HashSet<Long> visited = new HashSet<>();
            long cluster = entry.cluster;
            long remaining = entry.length;
            int position;
            @Override public int read() throws IOException {
                byte[] value = new byte[1];
                return read(value, 0, 1) == -1 ? -1 : Byte.toUnsignedInt(value[0]);
            }
            @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                Objects.checkFromIndexSize(offset, length, buffer.length);
                if (length == 0) return 0;
                if (remaining == 0) return -1;
                if (position == clusterBytes) {
                    cluster = next(cluster);
                    position = 0;
                }
                if (position == 0 && !visited.add(cluster)) throw corrupt("ciclo de clusters");
                int count = (int) Math.min(Math.min(remaining, length), clusterBytes - position);
                input.readFully(clusterOffset(cluster) + position, buffer, offset, count);
                position += count;
                remaining -= count;
                return count;
            }
        };
    }

    private long next(long cluster) throws IOException {
        checkCluster(cluster);
        ByteBuffer value = read(fatStart + cluster * fatWidth, fatWidth, endian);
        long next = fatWidth == 2 ? Short.toUnsignedLong(value.getShort()) : Integer.toUnsignedLong(value.getInt());
        if (next >= (fatWidth == 2 ? 0xFFF8L : 0xFFFFFFF8L)) return 0;
        checkCluster(next);
        return next;
    }

    private ByteBuffer read(long position, int size, ByteOrder order) throws IOException {
        byte[] bytes = new byte[size];
        input.readFully(position, bytes, 0, size);
        return ByteBuffer.wrap(bytes).order(order);
    }

    private long clusterOffset(long number) throws IOException {
        checkCluster(number);
        return dataStart + (number - 1) * clusterBytes;
    }

    private void checkCluster(long index) throws IOException {
        if (index < 1 || index > lastCluster) throw corrupt("cluster fora do volume: " + index);
    }

    private static IOException corrupt(String reason) { return new IOException("FATX inválido: " + reason); }
    @Override public void close() throws IOException { input.close(); }
}
