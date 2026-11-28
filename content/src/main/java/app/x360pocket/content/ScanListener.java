package app.x360pocket.content;

public interface ScanListener {
    /** {@code filesAnalyzed} = arquivos já examinados; {@code path} = o atual. */
    default void onProgress(long filesAnalyzed, String path) { }

    default boolean isCancelled() { return false; }

    ScanListener NONE = new ScanListener() { };
}
