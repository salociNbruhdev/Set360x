package app.x360pocket.conversion.xdvdfs;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** ISO (XDVDFS) -> pasta do jogo, com progresso real, cancelamento, rollback e verificação por hash. */
public final class XdvdfsExtractor {
    private static final int CHUNK = 1 << 20;

    private XdvdfsExtractor() { }

    /** Analisa a imagem sem gravar nada. */
    public static ImageSummary analyze(RandomAccessSource source) throws IOException {
        XdvdfsImage image = XdvdfsImage.open(source);
        return summarize(image, image.listEntries());
    }

    public static ExtractionResult extract(RandomAccessSource source, ExtractionSink sink,
                                           ExtractionOptions options, ProgressListener listener) throws IOException {
        ProgressListener l = listener == null ? ProgressListener.NONE : listener;
        l.onStage(ProgressListener.Stage.ANALYZING);
        XdvdfsImage image = XdvdfsImage.open(source);
        List<XdvdfsEntry> entries = image.listEntries();
        ImageSummary summary = summarize(image, entries);
        checkCancelled(l);

        l.onStage(ProgressListener.Stage.CHECKING_SPACE);
        if (!sink.isEmpty()) {
            throw new XdvdfsException(XdvdfsException.Kind.DESTINATION_NOT_EMPTY,
                    "O destino já contém arquivos. Escolha uma pasta vazia ou outro nome para evitar sobrescrita.");
        }
        if (options.availableBytes() >= 0 && options.availableBytes() < summary.totalBytes()) {
            throw new XdvdfsException(XdvdfsException.Kind.INSUFFICIENT_SPACE,
                    "Espaço insuficiente: necessário " + summary.totalBytes() + " bytes, disponível "
                            + options.availableBytes() + " bytes.");
        }

        List<String> created = new ArrayList<>();
        Map<String, String> hashes = new LinkedHashMap<>();
        try {
            writeAll(image, entries, sink, summary.totalBytes(), l, created, hashes);
            if (options.verify()) {
                verifyAll(entries, sink, summary.totalBytes(), l, hashes);
            }
        } catch (IOException | RuntimeException | Error e) {
            try {
                sink.rollback(created);
            } catch (IOException rollbackError) {
                e.addSuppressed(rollbackError);
            }
            throw e;
        }

        List<String> warnings = new ArrayList<>();
        if (!summary.hasDefaultXex()) {
            warnings.add("default.xex não foi encontrado na raiz do jogo; o console pode não iniciá-lo.");
        }
        return new ExtractionResult(summary, options.verify(), hashes, warnings);
    }

    private static void writeAll(XdvdfsImage image, List<XdvdfsEntry> entries, ExtractionSink sink, long total,
                                 ProgressListener l, List<String> created, Map<String, String> hashes)
            throws IOException {
        l.onStage(ProgressListener.Stage.EXTRACTING);
        byte[] buf = new byte[CHUNK];
        long done = 0;
        l.onProgress(0, total, "");
        for (XdvdfsEntry e : entries) {
            checkCancelled(l);
            if (e.isDirectory()) {
                sink.createDirectory(e.path());
                created.add(e.path());
                continue;
            }
            MessageDigest md = sha256();
            OutputStream out = sink.createFile(e.path());
            created.add(e.path());
            try {
                long off = 0;
                while (off < e.size()) {
                    checkCancelled(l);
                    int n = (int) Math.min(buf.length, e.size() - off);
                    image.readFileData(e, off, buf, n);
                    md.update(buf, 0, n);
                    out.write(buf, 0, n);
                    off += n;
                    done += n;
                    l.onProgress(done, total, e.path());
                }
            } catch (IOException | RuntimeException | Error ex) {
                try {
                    out.close();
                } catch (IOException closeError) {
                    ex.addSuppressed(closeError);
                }
                throw ex;
            }
            out.close();
            hashes.put(e.path(), hex(md.digest()));
        }
    }

    private static void verifyAll(List<XdvdfsEntry> entries, ExtractionSink sink, long total,
                                  ProgressListener l, Map<String, String> hashes) throws IOException {
        l.onStage(ProgressListener.Stage.VERIFYING);
        byte[] buf = new byte[CHUNK];
        long done = 0;
        l.onProgress(0, total, "");
        for (XdvdfsEntry e : entries) {
            if (e.isDirectory()) {
                continue;
            }
            MessageDigest md = sha256();
            long read = 0;
            try (InputStream in = sink.openFile(e.path())) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    checkCancelled(l);
                    md.update(buf, 0, n);
                    read += n;
                    done += n;
                    l.onProgress(done, total, e.path());
                }
            }
            if (read != e.size() || !hex(md.digest()).equals(hashes.get(e.path()))) {
                throw new XdvdfsException(XdvdfsException.Kind.VERIFICATION_FAILED,
                        "A verificação falhou em '" + e.path() + "': o arquivo gravado difere da imagem.");
            }
        }
    }

    public static ImageSummary summarize(XdvdfsImage image, List<XdvdfsEntry> entries) {
        int files = 0;
        int dirs = 0;
        long total = 0;
        boolean xex = false;
        for (XdvdfsEntry e : entries) {
            if (e.isDirectory()) {
                dirs++;
            } else {
                files++;
                total += e.size();
                if (e.path().toLowerCase(Locale.ROOT).equals("default.xex")) {
                    xex = true;
                }
            }
        }
        return new ImageSummary(image.layout(), files, dirs, total, xex);
    }

    private static void checkCancelled(ProgressListener l) throws XdvdfsException {
        if (l.isCancelled()) {
            throw new XdvdfsException(XdvdfsException.Kind.CANCELLED, "Operação cancelada pelo usuário.");
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
