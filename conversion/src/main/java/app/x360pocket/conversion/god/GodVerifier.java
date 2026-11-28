package app.x360pocket.conversion.god;

import app.x360pocket.conversion.xdvdfs.ProgressListener;
import app.x360pocket.conversion.xdvdfs.RandomAccessSource;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/**
 * Relê as partes gravadas e confere, de forma independente do escritor: tamanhos, hashes dos blocos,
 * listas de subtrechos, listas mestras, encadeamento entre partes, raiz e conteúdo contra a origem.
 */
public final class GodVerifier {
    private GodVerifier() { }

    public static void verify(RandomAccessSource source, long volumeOffset, long dataBytes,
                              PartStore store, GodResult result, ProgressListener listener) throws IOException {
        ProgressListener l = listener == null ? ProgressListener.NONE : listener;
        l.onStage(ProgressListener.Stage.VERIFYING);
        long totalBlocks = GodWriter.blockCount(dataBytes);
        int parts = GodWriter.partCount(dataBytes);
        if (parts != result.partCount()) {
            fail("Quantidade de partes inconsistente.");
        }
        byte[][] masterDigests = new byte[parts][];
        byte[][] masters = new byte[parts][];
        byte[] block = new byte[GodWriter.BLOCK_SIZE];
        byte[] expected = new byte[GodWriter.BLOCK_SIZE];
        long done = 0;
        l.onProgress(0, dataBytes, "");
        for (int p = 0; p < parts; p++) {
            long firstBlock = p * GodWriter.BLOCKS_PER_PART;
            long blocksInPart = Math.min(GodWriter.BLOCKS_PER_PART, totalBlocks - firstBlock);
            try (InputStream raw = store.openPart(p); DataInputStream in = new DataInputStream(raw)) {
                byte[] master = new byte[HashList.SIZE];
                in.readFully(master);
                long consumed = HashList.SIZE;
                int subIndex = 0;
                for (long b0 = 0; b0 < blocksInPart; b0 += GodWriter.BLOCKS_PER_SUBPART, subIndex++) {
                    if (l.isCancelled()) {
                        throw new GodException(GodException.Kind.CANCELLED, "Verificação cancelada.");
                    }
                    int n = (int) Math.min(GodWriter.BLOCKS_PER_SUBPART, blocksInPart - b0);
                    byte[] sub = new byte[HashList.SIZE];
                    in.readFully(sub);
                    consumed += HashList.SIZE;
                    if (!Arrays.equals(HashList.sha1(sub, 0, HashList.SIZE),
                            Arrays.copyOfRange(master, subIndex * HashList.HASH, (subIndex + 1) * HashList.HASH))) {
                        fail("Lista mestra não confere com a lista do subtrecho " + subIndex + " da parte " + p + ".");
                    }
                    for (int k = 0; k < n; k++) {
                        in.readFully(block);
                        consumed += GodWriter.BLOCK_SIZE;
                        if (!Arrays.equals(HashList.sha1(block, 0, block.length),
                                Arrays.copyOfRange(sub, k * HashList.HASH, (k + 1) * HashList.HASH))) {
                            fail("Hash de bloco incorreto (parte " + p + ", subtrecho " + subIndex + ", bloco " + k + ").");
                        }
                        long volPos = (firstBlock + b0 + k) * GodWriter.BLOCK_SIZE;
                        int want = (int) Math.max(0, Math.min(GodWriter.BLOCK_SIZE, dataBytes - volPos));
                        Arrays.fill(expected, (byte) 0);
                        if (want > 0) {
                            source.readFully(volumeOffset + volPos, expected, 0, want);
                        }
                        if (!Arrays.equals(block, expected)) {
                            fail("Conteúdo gravado difere da origem (parte " + p + ", offset " + volPos + ").");
                        }
                        done += want;
                    }
                    l.onProgress(done, dataBytes, PartStore.partName(p));
                }
                if (in.read() != -1) {
                    fail("A parte " + p + " tem bytes além do esperado.");
                }
                if (consumed != result.partSize(p) || consumed != GodWriter.partFileSize(blocksInPart)) {
                    fail("Tamanho da parte " + p + " inesperado.");
                }
                masters[p] = master;
                masterDigests[p] = HashList.sha1(master, 0, HashList.SIZE);
            }
        }
        for (int p = 0; p < parts - 1; p++) {
            long blocksInPart = Math.min(GodWriter.BLOCKS_PER_PART, totalBlocks - p * GodWriter.BLOCKS_PER_PART);
            int subs = (int) ((blocksInPart + GodWriter.BLOCKS_PER_SUBPART - 1) / GodWriter.BLOCKS_PER_SUBPART);
            byte[] chained = Arrays.copyOfRange(masters[p], subs * HashList.HASH, (subs + 1) * HashList.HASH);
            if (!Arrays.equals(chained, masterDigests[p + 1])) {
                fail("Encadeamento incorreto entre as partes " + p + " e " + (p + 1) + ".");
            }
        }
        if (!Arrays.equals(masterDigests[0], result.rootMhtDigest())) {
            fail("Hash raiz difere do calculado na gravação.");
        }
    }

    private static void fail(String msg) throws GodException {
        throw new GodException(GodException.Kind.VERIFICATION_FAILED, msg);
    }
}
