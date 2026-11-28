package app.x360pocket.content;

import java.util.List;

/** Um pacote (ou conjunto GOD) encontrado na varredura. */
public final class ContentItem {
    /** Caminho relativo à pasta 0000000000000000, com '/'. */
    public final String path;
    public final String fileName;
    /** Tamanho do arquivo do pacote. */
    public final long sizeBytes;
    /** Soma dos arquivos da pasta .data (partes do GOD); 0 se não houver. */
    public final long dataBytes;
    public final int dataFileCount;
    public final String folderTitleId;
    public final String folderTypeCode;
    /** null quando o arquivo não é um pacote legível. */
    public final StfsHeader header;
    public final IdState state;
    public final List<String> notes;
    /** Caminho do primeiro item com a mesma impressão digital, se este for duplicado. */
    public final String duplicateOf;

    ContentItem(String path, String fileName, long sizeBytes, long dataBytes, int dataFileCount,
                String folderTitleId, String folderTypeCode, StfsHeader header, IdState state,
                List<String> notes, String duplicateOf) {
        this.path = path;
        this.fileName = fileName;
        this.sizeBytes = sizeBytes;
        this.dataBytes = dataBytes;
        this.dataFileCount = dataFileCount;
        this.folderTitleId = folderTitleId;
        this.folderTypeCode = folderTypeCode;
        this.header = header;
        this.state = state;
        this.notes = notes;
        this.duplicateOf = duplicateOf;
    }

    ContentItem withDuplicateOf(String dup) {
        return new ContentItem(path, fileName, sizeBytes, dataBytes, dataFileCount, folderTitleId,
                folderTypeCode, header, state, notes, dup);
    }

    ContentItem withData(long bytes, int count) {
        return new ContentItem(path, fileName, sizeBytes, bytes, count, folderTitleId, folderTypeCode,
                header, state, notes, duplicateOf);
    }

    public long totalBytes() { return sizeBytes + dataBytes; }

    /** Title ID usado para agrupar: o do cabeçalho quando válido, senão o da pasta. */
    public String groupTitleId() { return header != null ? header.titleIdHex() : folderTitleId; }

    public Category category() {
        if (header != null) return header.category();
        return Category.MARKETPLACE;
    }
}
