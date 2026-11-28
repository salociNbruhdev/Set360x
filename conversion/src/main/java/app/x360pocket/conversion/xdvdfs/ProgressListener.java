package app.x360pocket.conversion.xdvdfs;

/** Callbacks de progresso real (bytes) e cancelamento cooperativo. Chamado na thread de trabalho. */
public interface ProgressListener {
    enum Stage { ANALYZING, CHECKING_SPACE, EXTRACTING, VERIFYING }

    default void onStage(Stage stage) { }

    /** {@code bytesTotal} = soma dos tamanhos dos arquivos; {@code currentPath} = arquivo em curso. */
    default void onProgress(long bytesDone, long bytesTotal, String currentPath) { }

    default boolean isCancelled() { return false; }

    ProgressListener NONE = new ProgressListener() { };
}
