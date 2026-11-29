package app.x360pocket.transfer;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.List;

/**
 * Um lado de uma transferência (pasta local, SAF ou servidor FTP). Todos os caminhos são
 * relativos à raiz do endpoint, com '/', e todos os erros saem como {@link TransferException}.
 *
 * <p>Um endpoint implementa pelo menos um dos estilos: fluxo ({@link #openRead}/{@link #openWrite}) ou
 * empurrar ({@link #readTo}/{@link #writeFrom}, como o cliente FTP faz).
 */
public interface Endpoint extends Closeable {
    String label();

    /** Raiz exclusiva. Um endpoint sem raiz identificável é executado sozinho. */
    default String concurrencyRoot() { return null; }

    /** @return null se não existir */
    EntryInfo stat(String path) throws IOException;

    List<EntryInfo> list(String dir) throws IOException;

    void mkdirs(String dir) throws IOException;

    void delete(String path) throws IOException;

    /** Falha com ALREADY_EXISTS se {@code to} existir (nunca sobrescreve). */
    void rename(String from, String to) throws IOException;

    /** Tamanho em bytes, ou -1 se não for possível saber. */
    default long size(String path) throws IOException {
        EntryInfo i = stat(path);
        return i == null || i.isDirectory() ? -1 : i.size();
    }

    /** Espaço livre no armazenamento de destino, ou -1 se o endpoint não informar. */
    default long usableSpace() throws IOException { return -1; }

    /** Aceita iniciar/continuar a partir de um deslocamento (REST, seek). Pode falhar na hora com RESUME_UNSUPPORTED. */
    boolean supportsResume();

    /** Consegue começar a ler de um deslocamento. Padrão: o mesmo que {@link #supportsResume()}. */
    default boolean supportsResumeRead() { return supportsResume(); }

    /** Consegue continuar um arquivo parcial já gravado. Padrão: o mesmo que {@link #supportsResume()}. */
    default boolean supportsResumeWrite() { return supportsResume(); }

    /** Pode devolver um InputStream por {@link #openRead}. */
    default boolean canPull() { return false; }

    /** Pode devolver um OutputStream por {@link #openWrite}. */
    default boolean canPushStream() { return false; }

    default InputStream openRead(String path, long offset) throws IOException {
        throw new TransferException(TransferException.Kind.UNSUPPORTED, label() + " não permite leitura por fluxo.");
    }

    /** offset 0: cria arquivo novo (falha se existir). offset &gt; 0: continua um parcial de exatamente esse tamanho. */
    default OutputStream openWrite(String path, long offset) throws IOException {
        throw new TransferException(TransferException.Kind.UNSUPPORTED, label() + " não permite gravação por fluxo.");
    }

    /** Empurra os bytes de {@code path} (a partir de {@code offset}) para {@code sink}. */
    default void readTo(String path, long offset, OutputStream sink, TransferProgress p) throws IOException {
        try (InputStream in = openRead(path, offset)) {
            Pump.copy(in, sink, offset, size(path), p);
        }
    }

    /** Grava {@code in} (já posicionado em {@code offset}) em {@code path}. */
    default void writeFrom(String path, long offset, InputStream in, long totalSize, TransferProgress p)
            throws IOException {
        try (OutputStream out = openWrite(path, offset)) {
            Pump.copy(in, out, offset, totalSize, p);
        }
    }

    /**
     * Descarta caches de listagem. A fila chama no início de cada trabalho (e ao retomar): mudanças feitas por
     * outros programas ou pelo próprio console entre dois trabalhos não podem ficar invisíveis.
     */
    default void refresh() { }

    /** Garante uma conexão utilizável (sem efeito em endpoints locais). */
    default void reconnect() throws IOException { }

    /** Avisos acumulados desde a última chamada (ex.: linhas de listagem não entendidas). */
    default List<String> drainWarnings() { return Collections.emptyList(); }

    @Override
    default void close() { }
}
