package app.x360pocket.transfer;

public interface TransferProgress {
    /** {@code done} inclui o trecho já existente na retomada; {@code total} = -1 se desconhecido. */
    default void onBytes(long done, long total) { }

    default boolean isCancelled() { return false; }

    TransferProgress NONE = new TransferProgress() { };
}
