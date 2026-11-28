package app.x360pocket.conversion.god;

import java.io.Closeable;
import java.io.IOException;

/** Saída com escrita posicional (precisa regravar a lista mestra no início do arquivo). */
public interface PositionalOutput extends Closeable {
    void writeAt(long position, byte[] b, int off, int len) throws IOException;
}
