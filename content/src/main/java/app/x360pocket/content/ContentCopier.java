package app.x360pocket.content;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Copia bytes sem alterá-los, recusa sobrescrita, confere por releitura (tamanho + SHA-256) e, se algo
 * falhar, apaga SOMENTE o arquivo que esta cópia criou.
 */
public final class ContentCopier {
    private static final int CHUNK = 1 << 20;

    public static final class Result {
        public final long bytes;
        public final String sha256;

        Result(long bytes, String sha256) {
            this.bytes = bytes;
            this.sha256 = sha256;
        }
    }

    private ContentCopier() { }

    /** @param expectedLength tamanho esperado (-1 se desconhecido) */
    public static Result copy(InputStream source, long expectedLength, ContentSink sink, String destRelative,
                              CopyProgress progress) throws IOException {
        CopyProgress p = progress == null ? CopyProgress.NONE : progress;
        validate(destRelative);
        if (sink.exists(destRelative)) {
            throw new ContentException(ContentException.Kind.DESTINATION_EXISTS,
                    "Já existe um arquivo em '" + destRelative + "'. Nada foi sobrescrito.");
        }
        int slash = destRelative.lastIndexOf('/');
        if (slash > 0) {
            sink.ensureDirectory(destRelative.substring(0, slash));
        }
        OutputStream out = sink.createFile(destRelative);
        try {
            MessageDigest md = sha256();
            byte[] buf = new byte[CHUNK];
            long done = 0;
            int n;
            p.onBytes(0, expectedLength);
            try {
                while ((n = source.read(buf)) > 0) {
                    if (p.isCancelled()) {
                        throw new ContentException(ContentException.Kind.CANCELLED, "Cópia cancelada.");
                    }
                    md.update(buf, 0, n);
                    out.write(buf, 0, n);
                    done += n;
                    p.onBytes(done, expectedLength);
                }
            } finally {
                out.close();
            }
            if (expectedLength >= 0 && done != expectedLength) {
                throw new ContentException(ContentException.Kind.VERIFICATION_FAILED,
                        "Foram lidos " + done + " bytes, mas o esperado era " + expectedLength + ".");
            }
            String expected = hex(md.digest());
            MessageDigest md2 = sha256();
            long reread = 0;
            try (InputStream in = sink.openFile(destRelative)) {
                while ((n = in.read(buf)) > 0) {
                    md2.update(buf, 0, n);
                    reread += n;
                }
            }
            if (reread != done || !hex(md2.digest()).equals(expected)) {
                throw new ContentException(ContentException.Kind.VERIFICATION_FAILED,
                        "A verificação falhou: o arquivo gravado difere do original.");
            }
            return new Result(done, expected);
        } catch (IOException | RuntimeException | Error e) {
            try {
                sink.delete(destRelative);
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    static void validate(String rel) throws ContentException {
        if (rel == null || rel.isEmpty() || rel.startsWith("/") || rel.contains("\\")) {
            throw unsafe(rel);
        }
        for (String seg : rel.split("/", -1)) {
            if (seg.isEmpty() || seg.equals(".") || seg.equals("..")) throw unsafe(rel);
            for (int i = 0; i < seg.length(); i++) {
                if (seg.charAt(i) < 0x20 || seg.charAt(i) == 0x7F) throw unsafe(rel);
            }
        }
    }

    private static ContentException unsafe(String rel) {
        return new ContentException(ContentException.Kind.UNSAFE_NAME, "Nome ou caminho inseguro: " + rel);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
