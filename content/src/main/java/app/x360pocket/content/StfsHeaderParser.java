package app.x360pocket.content;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/**
 * Lê o cabeçalho STFS a partir dos primeiros bytes do arquivo (no máximo {@link #READ_BYTES}).
 * Offsets confirmados no código do iso2god-rs (con_header.rs) e no modelo de cabeçalho LIVE dele.
 * Não verifica a assinatura RSA, só o SHA-1 do cabeçalho.
 */
public final class StfsHeaderParser {
    /** Bytes a ler do início do arquivo: cobre o cabeçalho típico (0xAD0E arredondado para 0xB000). */
    public static final int READ_BYTES = 0xB000;
    /** Mínimo para ler todos os campos usados (até o tamanho da miniatura em 0x1712). */
    public static final int MIN_BYTES = 0x1716;

    public enum Failure { TOO_SMALL, BAD_MAGIC, BAD_FIELDS }

    public static final class Result {
        private final StfsHeader header;
        private final Failure failure;
        private final String message;

        private Result(StfsHeader h, Failure f, String m) {
            this.header = h;
            this.failure = f;
            this.message = m;
        }

        public boolean ok() { return header != null; }
        public StfsHeader header() { return header; }
        public Failure failure() { return failure; }
        public String message() { return message; }
    }

    private StfsHeaderParser() { }

    /** @param len quantos bytes de {@code b} são válidos */
    public static Result parse(byte[] b, int len) {
        if (len < 4) {
            return fail(Failure.TOO_SMALL, "Arquivo menor que 4 bytes.");
        }
        String magic = new String(b, 0, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
        if (!magic.equals("CON ") && !magic.equals("LIVE") && !magic.equals("PIRS")) {
            return fail(Failure.BAD_MAGIC, "Não é um pacote STFS (assinatura CON/LIVE/PIRS ausente).");
        }
        if (len < MIN_BYTES) {
            return fail(Failure.TOO_SMALL, "Pacote truncado: só " + len + " bytes, o cabeçalho precisa de pelo menos " + MIN_BYTES + ".");
        }
        long headerSize = u32(b, 0x340);
        if (headerSize < 0x344 || headerSize > 0x10000) {
            return fail(Failure.BAD_FIELDS, "Tamanho de cabeçalho inválido: 0x" + Long.toHexString(headerSize) + ".");
        }
        int end = (int) ((headerSize + 0xFFF) & ~0xFFFL);
        StfsHeader.HashStatus hs = StfsHeader.HashStatus.NOT_VERIFIED;
        if (len >= end) {
            byte[] calc = sha1(b, 0x344, end - 0x344);
            hs = Arrays.equals(calc, Arrays.copyOfRange(b, 0x32C, 0x340))
                    ? StfsHeader.HashStatus.MATCH : StfsHeader.HashStatus.MISMATCH;
        }
        StfsHeader h = new StfsHeader(
                magic, headerSize, (int) u32(b, 0x344), (int) u32(b, 0x348), u64(b, 0x34C),
                u32(b, 0x354), u32(b, 0x358), u32(b, 0x35C), u32(b, 0x360),
                b[0x364] & 0xFF, b[0x365] & 0xFF, b[0x366] & 0xFF, b[0x367] & 0xFF,
                utf16(b, 0x411), utf16(b, 0xD11), utf16(b, 0x1611), utf16(b, 0x1691),
                hs, hex(sha1(b, 0, Math.min(len, READ_BYTES))));
        return new Result(h, null, null);
    }

    private static Result fail(Failure f, String m) {
        return new Result(null, f, m);
    }

    static String utf16(byte[] b, int off, int maxBytes) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i + 1 < maxBytes && off + i + 1 < b.length; i += 2) {
            char c = (char) (((b[off + i] & 0xFF) << 8) | (b[off + i + 1] & 0xFF));
            if (c == 0) break;
            sb.append(c < 0x20 ? '?' : c);
        }
        return sb.toString().trim();
    }

    private static String utf16(byte[] b, int off) {
        return utf16(b, off, 0x80);
    }

    static long u32(byte[] b, int o) {
        return ((b[o] & 0xFFL) << 24) | ((b[o + 1] & 0xFFL) << 16) | ((b[o + 2] & 0xFFL) << 8) | (b[o + 3] & 0xFFL);
    }

    static long u64(byte[] b, int o) {
        return (u32(b, o) << 32) | u32(b, o + 4);
    }

    static byte[] sha1(byte[] d, int off, int len) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            md.update(d, off, len);
            return md.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte x : bytes) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
