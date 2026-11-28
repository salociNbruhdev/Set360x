package app.x360pocket.conversion.xdvdfs;

/**
 * Posição da partição XDVDFS dentro do arquivo. Os deslocamentos são conhecimento da comunidade
 * (extract-xiso e similares); aqui só foram validados contra imagens SINTÉTICAS.
 */
public enum XdvdfsLayout {
    XISO("XISO (partição de jogo isolada)", 0L),
    XGD3("XGD3", 0x02080000L),
    XGD2("XGD2", 0x0FD90000L),
    XGD1("XGD1", 0x18300000L);

    private final String label;
    private final long offset;

    XdvdfsLayout(String label, long offset) {
        this.label = label;
        this.offset = offset;
    }

    public String label() {
        return label;
    }

    public long offset() {
        return offset;
    }
}
