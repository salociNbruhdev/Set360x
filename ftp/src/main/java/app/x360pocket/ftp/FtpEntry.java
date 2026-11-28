package app.x360pocket.ftp;

public final class FtpEntry {
    private final String name;
    private final boolean directory;
    private final long size;
    private final String modified;

    public FtpEntry(String name, boolean directory, long size, String modified) {
        this.name = name;
        this.directory = directory;
        this.size = size;
        this.modified = modified;
    }

    public String name() { return name; }
    public boolean isDirectory() { return directory; }
    /** Tamanho em bytes; -1 se o servidor não informou. */
    public long size() { return size; }
    /** Data como veio do servidor (sem interpretar fuso), ou vazio. */
    public String modified() { return modified; }
}
