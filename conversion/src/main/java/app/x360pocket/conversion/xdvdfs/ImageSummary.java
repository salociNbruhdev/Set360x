package app.x360pocket.conversion.xdvdfs;

public final class ImageSummary {
    private final XdvdfsLayout layout;
    private final int fileCount;
    private final int directoryCount;
    private final long totalBytes;
    private final boolean hasDefaultXex;

    ImageSummary(XdvdfsLayout layout, int fileCount, int directoryCount, long totalBytes, boolean hasDefaultXex) {
        this.layout = layout;
        this.fileCount = fileCount;
        this.directoryCount = directoryCount;
        this.totalBytes = totalBytes;
        this.hasDefaultXex = hasDefaultXex;
    }

    public XdvdfsLayout layout() { return layout; }
    public int fileCount() { return fileCount; }
    public int directoryCount() { return directoryCount; }
    public long totalBytes() { return totalBytes; }
    public boolean hasDefaultXex() { return hasDefaultXex; }
}
