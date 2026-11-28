package app.x360pocket.transfer;

public final class ItemSnapshot {
    public final String path;
    public final long size;
    public final ItemState state;
    public final long done;
    public final int retries;
    public final VerificationLevel verification;
    public final String message;
    public final TransferException.Kind errorKind;

    ItemSnapshot(String path, long size, ItemState state, long done, int retries, VerificationLevel verification,
                 String message, TransferException.Kind errorKind) {
        this.path = path;
        this.size = size;
        this.state = state;
        this.done = done;
        this.retries = retries;
        this.verification = verification;
        this.message = message;
        this.errorKind = errorKind;
    }

    @Override public String toString() {
        return path + " " + state + " " + done + "/" + size + (message == null ? "" : " (" + message + ")");
    }
}
