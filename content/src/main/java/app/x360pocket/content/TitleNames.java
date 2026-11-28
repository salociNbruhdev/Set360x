package app.x360pocket.content;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Lista embutida TitleID -> nome (derivada do iso2god-rs). Só serve de alternativa; sempre rotulada. */
public final class TitleNames {
    private final Map<String, String> names;

    private TitleNames(Map<String, String> names) { this.names = names; }

    public static TitleNames empty() { return new TitleNames(new HashMap<>()); }

    public static TitleNames fromStream(InputStream in) throws IOException {
        Map<String, String> m = new HashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab == 8) m.put(line.substring(0, 8).toUpperCase(), line.substring(9).trim());
            }
        }
        return new TitleNames(m);
    }

    /** Carrega o recurso embutido no módulo; devolve lista vazia se não existir. */
    public static TitleNames builtIn() {
        try (InputStream in = TitleNames.class.getResourceAsStream("titles.tsv")) {
            return in == null ? empty() : fromStream(in);
        } catch (IOException e) {
            return empty();
        }
    }

    public String find(String titleIdHex) { return names.get(titleIdHex.toUpperCase()); }

    public int size() { return names.size(); }
}
