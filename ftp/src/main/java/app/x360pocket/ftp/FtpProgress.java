package app.x360pocket.ftp;

public interface FtpProgress {
    /** {@code total} = tamanho total do arquivo, ou -1 se desconhecido. {@code done} inclui o trecho já existente na retomada. */
    default void onBytes(long done, long total) { }

    default boolean isCancelled() { return false; }

    FtpProgress NONE = new FtpProgress() { };
}
