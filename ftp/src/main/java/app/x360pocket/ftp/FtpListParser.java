package app.x360pocket.ftp;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parsers de MLSD (RFC 3659), LIST estilo Unix e LIST estilo DOS. Funções puras, testáveis. */
public final class FtpListParser {
    private static final Pattern UNIX = Pattern.compile(
            "^([\\-dlbcps])[rwxsStT\\-]{9}[+@.]?\\s+\\d+\\s+(?:\\S+\\s+)?\\S+\\s+(\\d+)\\s+"
                    + "([A-Za-z]{3}\\s+\\d{1,2}\\s+(?:\\d{4}|\\d{1,2}:\\d{2}))\\s+(.+)$");
    private static final Pattern DOS = Pattern.compile(
            "^(\\d{2}-\\d{2}-\\d{2,4})\\s+(\\d{1,2}:\\d{2}(?:[AaPp][Mm])?)\\s+(<DIR>|\\d+)\\s+(.+)$");

    private FtpListParser() { }

    public static FtpListing parseLines(List<String> lines, boolean mlsd) {
        List<FtpEntry> entries = new ArrayList<>();
        List<String> unparsed = new ArrayList<>();
        for (String raw : lines) {
            String line = stripCr(raw);
            if (line.trim().isEmpty() || line.startsWith("total ")) {
                continue;
            }
            Object r = mlsd ? parseMlsdLine(line) : parseListLine(line);
            if (r == null) {
                unparsed.add(line);
            } else if (r instanceof FtpEntry) {
                entries.add((FtpEntry) r);
            } // SKIP (".", "..", cdir, pdir) não vira entrada nem "não entendida"
        }
        return new FtpListing(entries, unparsed, mlsd);
    }

    private static final Object SKIP = new Object();

    private static Object parseMlsdLine(String line) {
        int sp = line.indexOf(' ');
        if (sp <= 0) {
            return null;
        }
        String name = line.substring(sp + 1);
        String type = "";
        long size = -1;
        String modify = "";
        for (String fact : line.substring(0, sp).split(";")) {
            int eq = fact.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String k = fact.substring(0, eq).toLowerCase(java.util.Locale.ROOT);
            String v = fact.substring(eq + 1);
            if (k.equals("type")) {
                type = v.toLowerCase(java.util.Locale.ROOT);
            } else if (k.equals("size")) {
                try {
                    size = Long.parseLong(v);
                } catch (NumberFormatException e) {
                    return null;
                }
            } else if (k.equals("modify")) {
                modify = v;
            }
        }
        if (type.equals("cdir") || type.equals("pdir") || name.equals(".") || name.equals("..")) {
            return SKIP;
        }
        if (type.isEmpty()) {
            return null;
        }
        return new FtpEntry(name, type.equals("dir"), size, modify);
    }

    private static Object parseListLine(String line) {
        Matcher m = UNIX.matcher(line);
        if (m.matches()) {
            String name = m.group(4);
            if (m.group(1).equals("l")) {
                int arrow = name.indexOf(" -> ");
                if (arrow > 0) {
                    name = name.substring(0, arrow);
                }
            }
            if (name.equals(".") || name.equals("..")) {
                return SKIP;
            }
            return new FtpEntry(name, m.group(1).equals("d"), Long.parseLong(m.group(2)), m.group(3));
        }
        m = DOS.matcher(line);
        if (m.matches()) {
            String name = m.group(4);
            if (name.equals(".") || name.equals("..")) {
                return SKIP;
            }
            boolean dir = m.group(3).equals("<DIR>");
            return new FtpEntry(name, dir, dir ? -1 : Long.parseLong(m.group(3)), m.group(1) + " " + m.group(2));
        }
        return null;
    }

    private static String stripCr(String s) {
        int n = s.length();
        while (n > 0 && (s.charAt(n - 1) == '\r' || s.charAt(n - 1) == '\n')) {
            n--;
        }
        return s.substring(0, n);
    }
}
