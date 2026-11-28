package app.x360pocket.conversion.god;

import app.x360pocket.conversion.xdvdfs.ImageSummary;
import app.x360pocket.conversion.xdvdfs.ProgressListener;
import app.x360pocket.conversion.xdvdfs.RandomAccessSource;
import app.x360pocket.conversion.xdvdfs.XdvdfsEntry;
import app.x360pocket.conversion.xdvdfs.XdvdfsExtractor;
import app.x360pocket.conversion.xdvdfs.XdvdfsImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * ISO XDVDFS → partes de dados GOD (Data0000...), com verificação por releitura.
 *
 * Veja {@link GodPackage} para gerar também o cabeçalho e a estrutura do pacote.
 */
public final class GodConverter {
    public static final class Outcome {
        private final GodResult result;
        private final ImageSummary image;
        private final long dataBytes;
        private final List<String> warnings;

        Outcome(GodResult result, ImageSummary image, long dataBytes, List<String> warnings) {
            this.result = result;
            this.image = image;
            this.dataBytes = dataBytes;
            this.warnings = warnings;
        }

        public GodResult result() { return result; }
        public ImageSummary image() { return image; }
        public long dataBytes() { return dataBytes; }
        public List<String> warnings() { return warnings; }
    }

    private GodConverter() { }

    /**
     * @param trimUnused se true, descarta o espaço após o último arquivo da imagem (reduz tamanho;
     *                   padrão conservador é false: converte o volume inteiro)
     */
    public static Outcome convert(RandomAccessSource source, PartStore store, boolean trimUnused,
                                  ProgressListener listener) throws IOException {
        ProgressListener l = listener == null ? ProgressListener.NONE : listener;
        l.onStage(ProgressListener.Stage.ANALYZING);
        XdvdfsImage image = XdvdfsImage.open(source);
        List<XdvdfsEntry> entries = image.listEntries();
        return convertVolume(source, image, entries, store, trimUnused, l, false);
    }

    static Outcome convertVolume(RandomAccessSource source, XdvdfsImage image, List<XdvdfsEntry> entries,
                                 PartStore store, boolean trimUnused, ProgressListener l,
                                 boolean withHeader) throws IOException {
        ImageSummary summary = XdvdfsExtractor.summarize(image, entries);
        long volumeOffset = image.layout().offset();
        long dataBytes = source.length() - volumeOffset;
        List<String> warnings = new ArrayList<>();
        if (trimUnused) {
            long used = Math.max((long) 33 * XdvdfsImage.SECTOR_SIZE, image.rootTableEnd());
            for (XdvdfsEntry e : entries) {
                long end = e.sector() * XdvdfsImage.SECTOR_SIZE + e.size();
                if (e.size() > 0 && end > used) {
                    used = end;
                }
            }
            dataBytes = Math.min(dataBytes, ((used + XdvdfsImage.SECTOR_SIZE - 1) / XdvdfsImage.SECTOR_SIZE)
                    * XdvdfsImage.SECTOR_SIZE);
            warnings.add("Redução ativada: o espaço após o último arquivo foi descartado; "
                    + "isso pode afetar a compatibilidade com alguns jogos.");
        }
        if (!summary.hasDefaultXex()) {
            warnings.add("default.xex não encontrado: não é possível identificar o jogo (title id/media id).");
        }
        if (!withHeader) warnings.add("Saída de diagnóstico: somente as partes de dados, sem cabeçalho GOD.");
        GodResult result = GodWriter.write(source, volumeOffset, dataBytes, store, l);
        try {
            GodVerifier.verify(source, volumeOffset, dataBytes, store, result, l);
        } catch (IOException | RuntimeException | Error e) {
            try {
                store.deleteParts(result.partCount());
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
        return new Outcome(result, summary, dataBytes, warnings);
    }
}
