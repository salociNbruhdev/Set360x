package app.x360pocket.transfer;

/** Caminhos relativos com '/', sempre validados antes de tocar em qualquer armazenamento. */
public final class PathUtil {
    private PathUtil() { }

    public static String join(String a, String b) {
        if (a == null || a.isEmpty()) return b == null ? "" : b;
        if (b == null || b.isEmpty()) return a;
        return a.endsWith("/") ? a + b : a + "/" + b;
    }

    public static String parent(String p) {
        int i = p.lastIndexOf('/');
        return i < 0 ? "" : p.substring(0, i);
    }

    public static String nameOf(String p) {
        return p.substring(p.lastIndexOf('/') + 1);
    }

    public static void validateName(String name) throws TransferException {
        if (name == null || name.isEmpty() || name.equals(".") || name.equals("..")
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) {
            throw unsafe(name);
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c == 0x7F) throw unsafe(name);
        }
    }

    /** "" é válido (a raiz). Caminho absoluto, ".." e barras invertidas são recusados. */
    public static void validateRelative(String rel) throws TransferException {
        if (rel == null) throw unsafe(null);
        if (rel.isEmpty()) return;
        for (String seg : rel.split("/", -1)) validateName(seg);
    }

    private static TransferException unsafe(String what) {
        return new TransferException(TransferException.Kind.UNSAFE_NAME, "Nome ou caminho inseguro: " + what);
    }
}
