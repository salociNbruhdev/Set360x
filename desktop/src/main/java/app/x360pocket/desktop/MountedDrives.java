package app.x360pocket.desktop;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class MountedDrives {
    private static final Pattern ESCAPED = Pattern.compile("\\\\([0-7]{3})");
    record Drive(Path mount, boolean readOnly, Path library) {
        @Override public String toString() {
            Path name = mount.getFileName();
            return (name == null ? mount : name) + (readOnly ? " · somente leitura" : "")
                    + (library != null ? " · jogos Xbox" : "");
        }
    }

    private MountedDrives() {}

    static List<Drive> discover() throws IOException {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            var drives = new LinkedHashMap<Path, Drive>();
            File[] roots = File.listRoots();
            if (roots == null) return List.of();
            for (File root : roots) {
                Path path = root.toPath();
                if (Files.isReadable(path)) {
                    drives.put(path, new Drive(path, !Files.isWritable(path), findLibrary(path)));
                }
            }
            return List.copyOf(drives.values());
        }
        return parse(Files.readAllLines(Path.of("/proc/self/mountinfo")));
    }

    static List<Drive> parse(List<String> lines) {
        var drives = new LinkedHashMap<Path, Drive>();
        for (String line : lines) {
            String[] fields = line.split(" ");
            int separator = java.util.Arrays.asList(fields).indexOf("-");
            if (fields.length < 10 || separator < 6 || fields.length <= separator + 2
                    || !fields[separator + 2].startsWith("/dev/")) continue;
            String mount = ESCAPED.matcher(fields[4]).replaceAll(match -> java.util.regex.Matcher.quoteReplacement(
                    String.valueOf((char) Integer.parseInt(match.group(1), 8))));
            Path path = Path.of(mount);
            if (!(path.startsWith("/media") || path.startsWith("/run/media") || path.startsWith("/mnt"))
                    || path.getNameCount() < 2) continue;
            drives.put(path, new Drive(path, fields[5].startsWith("ro,") || fields[5].equals("ro"),
                    findLibrary(path)));
        }
        return List.copyOf(drives.values());
    }

    private static Path findLibrary(Path root) {
        for (String location : List.of("Content/0000000000000000", "content/0000000000000000", "0000000000000000")) {
            Path library = root.resolve(location);
            if (Files.isDirectory(library)) return library;
        }
        return null;
    }
}
