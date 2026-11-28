package app.x360pocket.content;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Agrupa os itens por jogo e resolve o nome: manual > pacote > lista embutida > desconhecido. */
public final class ContentIndex {
    private ContentIndex() { }

    public static List<GameEntry> build(List<ContentItem> items, TitleNames db, Map<String, String> manual) {
        Map<String, List<ContentItem>> groups = new LinkedHashMap<>();
        for (ContentItem it : items) {
            groups.computeIfAbsent(it.groupTitleId(), k -> new ArrayList<>()).add(it);
        }
        List<GameEntry> out = new ArrayList<>();
        for (Map.Entry<String, List<ContentItem>> g : groups.entrySet()) {
            String id = g.getKey();
            List<String> notes = new ArrayList<>();
            String name = null;
            GameEntry.NameSource src = GameEntry.NameSource.UNKNOWN;
            String man = manual == null ? null : manual.get(id);
            if (man != null && !man.trim().isEmpty()) {
                name = man.trim();
                src = GameEntry.NameSource.MANUAL;
            } else {
                String fromPkg = nameFromPackages(g.getValue(), notes);
                if (fromPkg != null) {
                    name = fromPkg;
                    src = GameEntry.NameSource.PACKAGE;
                } else {
                    String fromDb = db == null ? null : db.find(id);
                    if (fromDb != null && !fromDb.isEmpty()) {
                        name = fromDb;
                        src = GameEntry.NameSource.BUILT_IN_LIST;
                    }
                }
            }
            out.add(new GameEntry(id, name, src, g.getValue(), notes));
        }
        out.sort((a, b) -> {
            if ((a.name == null) != (b.name == null)) return a.name == null ? 1 : -1;
            int c = a.displayName().compareToIgnoreCase(b.displayName());
            return c != 0 ? c : a.titleId.compareTo(b.titleId);
        });
        return out;
    }

    /** Nome do título gravado nos pacotes: o mais frequente; jogos (GOD etc.) desempatam. */
    private static String nameFromPackages(List<ContentItem> items, List<String> notes) {
        Map<String, Integer> score = new HashMap<>();
        for (ContentItem it : items) {
            if (it.header == null || it.header.titleName.isEmpty()) continue;
            score.merge(it.header.titleName, it.header.category() == Category.GAME ? 2 : 1, Integer::sum);
        }
        if (score.isEmpty()) return null;
        String best = null;
        for (Map.Entry<String, Integer> e : score.entrySet()) {
            if (best == null || e.getValue() > score.get(best)
                    || (e.getValue().equals(score.get(best)) && e.getKey().compareTo(best) < 0)) best = e.getKey();
        }
        if (score.size() > 1) {
            notes.add("Os pacotes trazem nomes diferentes para este título: " + String.join(" | ", new java.util.TreeSet<>(score.keySet())) + ".");
        }
        return best;
    }

    /** Filtro por nome ou Title ID (sem diferenciar maiúsculas); texto vazio devolve tudo. */
    public static List<GameEntry> filter(List<GameEntry> games, String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return games;
        List<GameEntry> out = new ArrayList<>();
        for (GameEntry g : games) {
            if (g.titleId.toLowerCase(Locale.ROOT).contains(q) || g.displayName().toLowerCase(Locale.ROOT).contains(q)) {
                out.add(g);
            }
        }
        return out;
    }
}
