package app.x360pocket.content;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Destino de cópia (pasta local na JVM, pasta do SAF no Android). Caminhos relativos com '/'. */
public interface ContentSink {
    boolean exists(String relativePath) throws IOException;

    /** Cria as pastas que faltam (não destrutivo). */
    void ensureDirectory(String relativePath) throws IOException;

    /** Cria arquivo novo; deve falhar se já existir. */
    OutputStream createFile(String relativePath) throws IOException;

    InputStream openFile(String relativePath) throws IOException;

    /** Remove um arquivo criado por esta cópia (limpeza de resultado parcial). */
    void delete(String relativePath) throws IOException;
}
