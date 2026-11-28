package app.x360pocket.conversion.xdvdfs;

/** Arquivo ou diretório dentro da imagem. {@code path} usa '/' e é relativo à raiz do jogo. */
public final class XdvdfsEntry {
    private final String path;
    private final boolean directory;
    private final long sector;
    private final long size;

    XdvdfsEntry(String path, boolean directory, long sector, long size) {
        this.path = path;
        this.directory = directory;
        this.sector = sector;
        this.size = size;
    }

    public String path() { return path; }
    public boolean isDirectory() { return directory; }
    public long sector() { return sector; }
    public long size() { return size; }
}
