package app.x360pocket.content;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Random;

/**
 * Monta pacotes STFS de teste a partir do modelo de cabeçalho LIVE real do iso2god-rs
 * (empty_live.bin, 0xB000 bytes), gravando os campos nos mesmos offsets e recalculando o SHA-1
 * do cabeçalho como o con_header.rs (finalize) faz. Não são pacotes assinados pela Microsoft.
 */
public final class StfsPackageBuilder {
    String magic = "LIVE";
    long titleId;
    long mediaId = 0x11223344L;
    long version = 0;
    long baseVersion = 0;
    int contentType = 0x00000002;
    String titleName = "";
    String displayName = "";
    int bodyBytes = 4096;
    long seed = 1;

    static byte[] template() throws IOException {
        try (InputStream in = StfsPackageBuilder.class.getResourceAsStream("/empty_live.bin")) {
            if (in == null) throw new IOException("empty_live.bin não encontrado no classpath de testes");
            return in.readAllBytes();
        }
    }

    public StfsPackageBuilder title(long id, String name) { this.titleId = id; this.titleName = name; return this; }
    StfsPackageBuilder type(int t) { this.contentType = t; return this; }
    StfsPackageBuilder versions(long v, long base) { this.version = v; this.baseVersion = base; return this; }
    StfsPackageBuilder display(String n) { this.displayName = n; return this; }
    StfsPackageBuilder body(int n, long seed) { this.bodyBytes = n; this.seed = seed; return this; }

    public byte[] build() throws Exception {
        byte[] h = template();
        System.arraycopy(magic.getBytes(StandardCharsets.ISO_8859_1), 0, h, 0, 4);
        put32(h, 0x344, contentType & 0xFFFFFFFFL);
        put32(h, 0x354, mediaId);
        put32(h, 0x358, version);
        put32(h, 0x35C, baseVersion);
        put32(h, 0x360, titleId);
        putUtf16(h, 0x411, displayName);
        putUtf16(h, 0x1691, titleName);
        byte[] digest = MessageDigest.getInstance("SHA-1").digest(Arrays.copyOfRange(h, 0x344, 0xB000));
        System.arraycopy(digest, 0, h, 0x32C, 20);
        byte[] body = new byte[bodyBytes];
        new Random(seed).nextBytes(body);
        byte[] all = Arrays.copyOf(h, h.length + body.length);
        System.arraycopy(body, 0, all, h.length, body.length);
        return all;
    }

    static void put32(byte[] b, int o, long v) {
        b[o] = (byte) (v >>> 24); b[o + 1] = (byte) (v >>> 16); b[o + 2] = (byte) (v >>> 8); b[o + 3] = (byte) v;
    }

    private static void putUtf16(byte[] b, int off, String s) {
        Arrays.fill(b, off, off + 0x80, (byte) 0);
        byte[] enc = s.getBytes(StandardCharsets.UTF_16BE);
        System.arraycopy(enc, 0, b, off, Math.min(enc.length, 0x7E));
    }
}
