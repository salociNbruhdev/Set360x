package app.x360pocket.content;

public interface CopyProgress {
    default void onBytes(long done, long total) { }

    default boolean isCancelled() { return false; }

    CopyProgress NONE = new CopyProgress() { };
}
