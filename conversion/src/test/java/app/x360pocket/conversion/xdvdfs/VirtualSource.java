package app.x360pocket.conversion.xdvdfs;

import java.io.EOFException;
import java.io.IOException;
import java.util.Arrays;

/** Fonte em memória com "prefixo virtual" de zeros, para simular layouts com grandes deslocamentos. */
final class VirtualSource implements RandomAccessSource {
    private final byte[] image;
    private final long base;
    private final long failFrom;

    VirtualSource(byte[] image, long base) {
        this(image, base, Long.MAX_VALUE);
    }

    /** Lança IOException em qualquer leitura que alcance {@code failFrom} (offset absoluto). */
    VirtualSource(byte[] image, long base, long failFrom) {
        this.image = image;
        this.base = base;
        this.failFrom = failFrom;
    }

    @Override
    public long length() {
        return base + image.length;
    }

    @Override
    public void readFully(long offset, byte[] dst, int dstOff, int len) throws IOException {
        if (offset < 0 || offset + len > length()) {
            throw new EOFException("Leitura além do fim: " + offset + "+" + len);
        }
        if (offset + len > failFrom) {
            throw new IOException("Falha de leitura simulada em " + offset);
        }
        int zeros = (int) Math.max(0, Math.min(len, base - offset));
        Arrays.fill(dst, dstOff, dstOff + zeros, (byte) 0);
        if (len - zeros > 0) {
            System.arraycopy(image, (int) (offset + zeros - base), dst, dstOff + zeros, len - zeros);
        }
    }

    @Override
    public void close() { }
}
