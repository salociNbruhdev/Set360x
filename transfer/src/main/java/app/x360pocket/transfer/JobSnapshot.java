package app.x360pocket.transfer;

import java.util.Collections;
import java.util.List;

/** Foto imutável de um trabalho. {@code items} só vem preenchido em {@link TransferQueue#snapshot}. */
public final class JobSnapshot {
    public final long id;
    public final String label;
    public final JobState state;
    public final String message;
    public final int totalItems;
    public final int doneItems;
    public final int skippedItems;
    public final int failedItems;
    public final long totalBytes;
    public final long doneBytes;
    public final String currentItem;
    public final long bytesPerSecond;
    public final long remainingSeconds;
    public final List<String> warnings;
    public final List<ItemSnapshot> items;

    JobSnapshot(long id, String label, JobState state, String message, int totalItems, int doneItems,
                int skippedItems, int failedItems, long totalBytes, long doneBytes, String currentItem,
                long bytesPerSecond, List<String> warnings, List<ItemSnapshot> items) {
        this.id = id;
        this.label = label;
        this.state = state;
        this.message = message;
        this.totalItems = totalItems;
        this.doneItems = doneItems;
        this.skippedItems = skippedItems;
        this.failedItems = failedItems;
        this.totalBytes = totalBytes;
        this.doneBytes = doneBytes;
        this.currentItem = currentItem;
        this.bytesPerSecond = bytesPerSecond;
        this.remainingSeconds = bytesPerSecond > 0 && totalBytes > doneBytes
                ? 1 + (totalBytes - doneBytes - 1) / bytesPerSecond : -1;
        this.warnings = Collections.unmodifiableList(warnings);
        this.items = Collections.unmodifiableList(items);
    }

    @Override public String toString() {
        return "Job#" + id + " " + state + " " + doneItems + "+" + skippedItems + "/" + totalItems
                + " falhas=" + failedItems + " bytes=" + doneBytes + "/" + totalBytes;
    }
}
