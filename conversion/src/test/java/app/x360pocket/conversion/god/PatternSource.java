package app.x360pocket.conversion.god;

import app.x360pocket.conversion.xdvdfs.RandomAccessSource;
import java.io.EOFException;
import java.io.IOException;

/** Fonte sintética grande sem ocupar memória: o byte em cada posição é uma função determinística. */
final class PatternSource implements RandomAccessSource {
    private final long length;

    PatternSource(long length) {
        this.length = length;
    }

    static byte at(long pos) {
        long x = pos * 0x9E3779B97F4A7C15L;
        x ^= (x >>> 29);
        return (byte) (x >>> 17);
    }

    @Override public long length() { return length; }

    @Override
    public void readFully(long offset, byte[] dst, int dstOff, int len) throws IOException {
        if (offset < 0 || offset + len > length) {
            throw new EOFException();
        }
        for (int i = 0; i < len; i++) {
            dst[dstOff + i] = at(offset + i);
        }
    }

    @Override public void close() { }
}
