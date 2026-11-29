package app.x360pocket.desktop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads the big-endian XDBF tables used by Xbox 360 SPA and GPD files. */
final class XboxGameData {
    private static final int XACH = 0x58414348;
    private static final int XSTR = 0x58535452;
    private static final int XTHD = 0x58544844;
    record Achievement(long id, String name, String description, int score, Boolean unlocked, byte[] image) {}
    record GameData(byte[] icon, List<Achievement> achievements, boolean catalog) {}
    private record Key(int section, long id) {}

    private XboxGameData() {}

    static GameData read(Path path, String titleId) throws IOException {
        byte[] data;
        try (var in = Files.newInputStream(path)) {
            data = in.readNBytes(16 * 1024 * 1024 + 1);
        }
        if (data.length > 16 * 1024 * 1024 || data.length < 24) throw invalid();
        var file = ByteBuffer.wrap(data);
        if (file.getInt(0) != 0x58444246) throw invalid();
        long capacity = unsigned(file.getInt(8));
        long count = unsigned(file.getInt(12));
        long base = 24 + 18 * capacity + 8 * unsigned(file.getInt(16));
        if (base > data.length || count > capacity || count > 10_000) throw invalid();
        Map<Key, ByteBuffer> entries = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            int index = 24 + 18 * i;
            var key = new Key(Short.toUnsignedInt(file.getShort(index)), file.getLong(index + 2));
            long at = base + unsigned(file.getInt(index + 10));
            long length = unsigned(file.getInt(index + 14));
            if (at + length > data.length) throw invalid();
            entries.put(key, file.slice((int) at, (int) length));
        }
        var achievements = entries.get(new Key(1, XACH));
        var icon = image(entries.get(new Key(2, 0x8000)));
        if (achievements != null) {
            var header = entries.get(new Key(1, XTHD));
            if (header != null && (header.limit() < 16 || header.getInt(0) != XTHD
                    || unsigned(header.getInt(12)) != Long.parseUnsignedLong(titleId, 16))) throw wrongGame();
            return new GameData(icon, readSpa(achievements, entries), true);
        }
        if (!path.getFileName().toString().equalsIgnoreCase(titleId + ".gpd")) throw wrongGame();
        var records = new ArrayList<Achievement>();
        for (var entry : entries.entrySet()) {
            var key = entry.getKey();
            if (key.section != 1 || key.id == 0x100000000L || key.id == 0x200000000L) continue;
            var value = entry.getValue();
            if (value.limit() < 28 || value.getInt(0) != 28 || records.size() >= 1000) throw invalid();
            long id = unsigned(value.getInt(4));
            byte[] art = image(entries.get(new Key(2, unsigned(value.getInt(8)))));
            boolean unlocked = (value.getInt(16) & 0x30000) != 0;
            value.position(28);
            String name = terminated(value);
            String earned = terminated(value);
            String locked = terminated(value);
            records.add(new Achievement(id, name, unlocked || locked.isBlank() ? earned : locked, value.getInt(12), unlocked, art));
        }
        records.sort(Comparator.comparingLong(Achievement::id));
        return new GameData(icon, List.copyOf(records), false);
    }

    private static List<Achievement> readSpa(ByteBuffer table, Map<Key, ByteBuffer> entries) throws IOException {
        int count = sectionCount(table, XACH);
        if (count > 1000 || 14 + 36 * count > table.limit()) throw invalid();
        Map<Integer, String> strings = new LinkedHashMap<>();
        var defaultLanguage = entries.get(new Key(1, 0x58535443));
        List<ByteBuffer> preferred = new ArrayList<>();
        preferred.add(entries.get(new Key(3, 9))); // Portuguese
        if (defaultLanguage != null && defaultLanguage.limit() >= 16) {
            preferred.add(entries.get(new Key(3, unsigned(defaultLanguage.getInt(12)))));
        }
        preferred.add(entries.get(new Key(3, 1))); // English
        entries.forEach((key, value) -> { if (key.section == 3) preferred.add(value); });
        for (var block : preferred) {
            if (block == null) continue;
            var text = block.duplicate();
            int length = sectionCount(text, XSTR);
            text.position(14);
            for (int i = 0; i < length; i++) {
                if (text.remaining() < 4) throw invalid();
                int id = Short.toUnsignedInt(text.getShort());
                int size = Short.toUnsignedInt(text.getShort());
                if (size > text.remaining()) throw invalid();
                byte[] bytes = new byte[size];
                text.get(bytes);
                strings.putIfAbsent(id, new String(bytes, StandardCharsets.UTF_8).replace("\0", "").strip());
            }
        }
        var result = new ArrayList<Achievement>();
        for (int i = 0; i < count; i++) {
            int at = 14 + i * 36;
            int id = Short.toUnsignedInt(table.getShort(at));
            int title = Short.toUnsignedInt(table.getShort(at + 2));
            int description = Short.toUnsignedInt(table.getShort(at + 4));
            int locked = Short.toUnsignedInt(table.getShort(at + 6));
            result.add(new Achievement(id, strings.getOrDefault(title, "Conquista " + id),
                    strings.getOrDefault(description, strings.getOrDefault(locked, "")),
                    Short.toUnsignedInt(table.getShort(at + 12)), null,
                    image(entries.get(new Key(2, unsigned(table.getInt(at + 8)))))));
        }
        return List.copyOf(result);
    }

    private static int sectionCount(ByteBuffer section, int magic) throws IOException {
        if (section.limit() < 14 || section.getInt(0) != magic || section.getInt(4) != 1) throw invalid();
        return Short.toUnsignedInt(section.getShort(12));
    }

    private static String terminated(ByteBuffer bytes) throws IOException {
        var text = new StringBuilder();
        while (bytes.remaining() >= 2 && text.length() < 4096) {
            char c = bytes.getChar();
            if (c == 0) return text.toString();
            text.append(c);
        }
        throw invalid();
    }

    private static byte[] image(ByteBuffer bytes) {
        if (bytes == null || bytes.limit() > 128 * 1024) return null;
        byte[] pixels = new byte[bytes.limit()];
        bytes.duplicate().get(pixels);
        return pixels;
    }

    private static IOException invalid() { return new IOException("Arquivo de conquistas XDBF inválido ou truncado."); }
    private static IOException wrongGame() { return new IOException("O arquivo de conquistas não corresponde ao jogo selecionado."); }
    private static long unsigned(int value) { return Integer.toUnsignedLong(value); }
}
