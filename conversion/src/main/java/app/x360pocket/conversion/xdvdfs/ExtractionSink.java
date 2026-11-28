package app.x360pocket.conversion.xdvdfs;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * Destino da extração. Todos os caminhos são relativos à raiz do destino e usam '/'.
 * Implementações devem recusar sobrescrita e nunca gravar fora da raiz.
 */
public interface ExtractionSink {
    /** true se a raiz não existe ou não tem nenhum item. */
    boolean isEmpty() throws IOException;

    void createDirectory(String relativePath) throws IOException;

    /** Cria arquivo novo; deve falhar se já existir. */
    OutputStream createFile(String relativePath) throws IOException;

    InputStream openFile(String relativePath) throws IOException;

    /** Remove, do último para o primeiro, o que a extração criou. Melhor esforço. */
    void rollback(List<String> createdPaths) throws IOException;
}
