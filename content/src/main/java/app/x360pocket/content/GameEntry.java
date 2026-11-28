package app.x360pocket.content;

import java.util.ArrayList;
import java.util.List;

/** Um jogo (Title ID) e tudo que foi associado a ele. */
public final class GameEntry {
    public enum NameSource {
        MANUAL("definido por você"),
        PACKAGE("lido do pacote"),
        BUILT_IN_LIST("lista embutida (não vem do pacote)"),
        UNKNOWN("desconhecido");

        private final String label;

        NameSource(String label) { this.label = label; }

        public String label() { return label; }
    }

    public final String titleId;
    /** null quando desconhecido: a UI deve mostrar o Title ID e oferecer nomear manualmente. */
    public final String name;
    public final NameSource nameSource;
    public final List<ContentItem> items;
    public final List<String> notes;

    GameEntry(String titleId, String name, NameSource source, List<ContentItem> items, List<String> notes) {
        this.titleId = titleId;
        this.name = name;
        this.nameSource = source;
        this.items = items;
        this.notes = notes;
    }

    public List<ContentItem> items(Category c) {
        List<ContentItem> out = new ArrayList<>();
        for (ContentItem i : items) if (i.category() == c && i.header != null) out.add(i);
        return out;
    }

    public int count(Category c) { return items(c).size(); }

    /** Itens que não são pacotes legíveis (não categorizáveis). */
    public List<ContentItem> unidentified() {
        List<ContentItem> out = new ArrayList<>();
        for (ContentItem i : items) if (i.header == null) out.add(i);
        return out;
    }

    public long totalBytes() {
        long t = 0;
        for (ContentItem i : items) t += i.totalBytes();
        return t;
    }

    public String displayName() { return name != null ? name : "Título " + titleId; }
}
