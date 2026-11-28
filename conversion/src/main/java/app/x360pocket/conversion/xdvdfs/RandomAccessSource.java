package app.x360pocket.conversion.xdvdfs;

import java.io.Closeable;
import java.io.IOException;

/** Fonte de leitura posicional. Nunca carrega a imagem inteira em memória. */
public interface RandomAccessSource extends Closeable {
    long length() throws IOException;

    /** Lê exatamente {@code len} bytes em {@code offset}; lança EOFException se acabar antes. */
    void readFully(long offset, byte[] dst, int dstOff, int len) throws IOException;
}
