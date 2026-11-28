package app.x360pocket.conversion.god;

import app.x360pocket.conversion.xdvdfs.ProgressListener;
import app.x360pocket.conversion.xdvdfs.RandomAccessSource;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Gera os arquivos de dados (Data0000...) de um pacote Games on Demand, no layout descrito pela
 * documentação do iso2god-rs: lista mestra (0x1000) + [lista do subtrecho (0x1000) + 204 blocos de
 * 0x1000] repetidos, até 203 subtrechos por parte, com encadeamento das listas mestras entre partes.
 *
 * NÃO escreve o cabeçalho CON (arquivo de metadados que o console exige): sem ele o resultado
 * NÃO é um pacote GOD utilizável.
 */
public final class GodWriter {
    public static final int BLOCK_SIZE = 0x1000;
    public static final int BLOCKS_PER_SUBPART = 0xCC;
    public static final int SUBPARTS_PER_PART = 0xCB;
    public static final long BLOCKS_PER_PART = (long) BLOCKS_PER_SUBPART * SUBPARTS_PER_PART; // 0xA1C4
    private static final int SUBPART_BYTES = BLOCKS_PER_SUBPART * BLOCK_SIZE;

    private GodWriter() { }

    public static long blockCount(long dataBytes) {
        return (dataBytes + BLOCK_SIZE - 1) / BLOCK_SIZE;
    }

    public static int partCount(long dataBytes) {
        return (int) ((blockCount(dataBytes) + BLOCKS_PER_PART - 1) / BLOCKS_PER_PART);
    }

    /** Tamanho exato do arquivo de uma parte com {@code blocks} blocos de dados. */
    public static long partFileSize(long blocks) {
        long subparts = (blocks + BLOCKS_PER_SUBPART - 1) / BLOCKS_PER_SUBPART;
        return BLOCK_SIZE + subparts * BLOCK_SIZE + blocks * BLOCK_SIZE;
    }

    /**
     * Lê {@code dataBytes} bytes a partir de {@code volumeOffset} e grava as partes em {@code store}.
     * O último bloco é preenchido com zeros se {@code dataBytes} não for múltiplo de 0x1000
     * (suposição: o comportamento exato do iso2god-rs nesse caso não foi confirmado).
     */
    public static GodResult write(RandomAccessSource source, long volumeOffset, long dataBytes,
                                  PartStore store, ProgressListener listener) throws IOException {
        ProgressListener l = listener == null ? ProgressListener.NONE : listener;
        if (dataBytes <= 0) {
            throw new GodException(GodException.Kind.INVALID_ARGUMENT, "Volume de dados vazio.");
        }
        if (volumeOffset < 0 || volumeOffset + dataBytes > source.length()) {
            throw new GodException(GodException.Kind.INVALID_ARGUMENT,
                    "O volume de dados ultrapassa o tamanho do arquivo de origem.");
        }
        long totalBlocks = blockCount(dataBytes);
        int parts = partCount(dataBytes);
        List<PositionalOutput> outs = new ArrayList<>();
        List<HashList> masters = new ArrayList<>();
        long[] sizes = new long[parts];
        int created = 0;
        try {
            l.onStage(ProgressListener.Stage.EXTRACTING);
            l.onProgress(0, dataBytes, "");
            byte[] buf = new byte[SUBPART_BYTES];
            long done = 0;
            for (int p = 0; p < parts; p++) {
                long firstBlock = p * BLOCKS_PER_PART;
                long blocksInPart = Math.min(BLOCKS_PER_PART, totalBlocks - firstBlock);
                PositionalOutput out = store.createPart(p);
                created++;
                outs.add(out);
                HashList master = new HashList();
                masters.add(master);
                out.writeAt(0, new byte[HashList.SIZE], 0, HashList.SIZE); // lista mestra provisória
                long pos = HashList.SIZE;
                for (long sp = 0; sp * BLOCKS_PER_SUBPART < blocksInPart; sp++) {
                    check(l);
                    int n = (int) Math.min(BLOCKS_PER_SUBPART, blocksInPart - sp * BLOCKS_PER_SUBPART);
                    long volPos = (firstBlock + sp * BLOCKS_PER_SUBPART) * BLOCK_SIZE;
                    int want = (int) Math.min((long) n * BLOCK_SIZE, dataBytes - volPos);
                    source.readFully(volumeOffset + volPos, buf, 0, want);
                    Arrays.fill(buf, want, n * BLOCK_SIZE, (byte) 0);
                    HashList sub = new HashList();
                    for (int b = 0; b < n; b++) {
                        sub.add(HashList.sha1(buf, b * BLOCK_SIZE, BLOCK_SIZE));
                    }
                    out.writeAt(pos, sub.buffer, 0, HashList.SIZE);
                    pos += HashList.SIZE;
                    master.add(sub.digest());
                    out.writeAt(pos, buf, 0, n * BLOCK_SIZE);
                    pos += (long) n * BLOCK_SIZE;
                    done += want;
                    l.onProgress(done, dataBytes, PartStore.partName(p));
                }
                sizes[p] = pos;
            }
            // encadeamento das listas mestras, da última parte para a primeira
            byte[] next = null;
            for (int p = parts - 1; p >= 0; p--) {
                HashList m = masters.get(p);
                if (next != null) {
                    m.add(next);
                }
                outs.get(p).writeAt(0, m.buffer, 0, HashList.SIZE);
                next = m.digest();
            }
            for (PositionalOutput o : outs) {
                o.close();
            }
            outs.clear();
            return new GodResult(parts, totalBlocks, dataBytes, next, sizes);
        } catch (IOException | RuntimeException | Error e) {
            for (PositionalOutput o : outs) {
                try {
                    o.close();
                } catch (IOException ignored) {
                    // melhor esforço
                }
            }
            try {
                store.deleteParts(created);
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    private static void check(ProgressListener l) throws GodException {
        if (l.isCancelled()) {
            throw new GodException(GodException.Kind.CANCELLED, "Conversão cancelada pelo usuário.");
        }
    }
}
