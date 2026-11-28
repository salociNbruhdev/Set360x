package app.x360pocket.transfer;

/** Metadados mínimos de um arquivo ou pasta num {@link Endpoint}. {@code size} = -1 se desconhecido/pasta. */
public final class EntryInfo {
    private final String name;
    private final boolean directory;
    private final long size;

    public EntryInfo(String name, boolean directory, long size) {
        this.name = name;
        this.directory = directory;
        this.size = size;
    }

    public String name() { return name; }
    public boolean isDirectory() { return directory; }
    public long size() { return size; }

    @Override public String toString() { return (directory ? "[D]" : "[F]") + name + ":" + size; }
}
