package app.x360pocket.desktop;

import app.x360pocket.content.GameEntry;
import java.awt.BorderLayout;
import java.awt.Font;
import java.nio.file.Path;
import java.util.List;
import java.util.prefs.Preferences;
import java.util.function.BiConsumer;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

import static app.x360pocket.desktop.DesktopApp.*;

final class AchievementsPanel {
    final JPanel panel = new JPanel(new BorderLayout(0, 8));
    private final DesktopApp app;
    private final Preferences settings;
    private final BiConsumer<String, ImageIcon> titleIcon;
    private final JLabel heading = new JLabel("Selecione um jogo na biblioteca.");
    private final JLabel summary = new JLabel(" ");
    private final DefaultListModel<Tile> model = new DefaultListModel<>();
    private final JButton load;
    private GameEntry game;

    private record Tile(XboxGameData.Achievement entry, ImageIcon icon) {}
    private record View(XboxGameData.GameData source, List<Tile> tiles, ImageIcon title) {}

    AchievementsPanel(DesktopApp app, Preferences settings, BiConsumer<String, ImageIcon> titleIcon) {
        this.app = app;
        this.settings = settings;
        this.titleIcon = titleIcon;
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, 17f));
        panel.setBorder(new EmptyBorder(11, 0, 0, 0));
        var top = new JPanel(new BorderLayout(0, 7));
        top.add(heading, BorderLayout.NORTH);
        top.add(summary);
        panel.add(top, BorderLayout.NORTH);
        var list = new JList<>(model);
        list.setFixedCellHeight(78);
        list.setCellRenderer((items, tile, index, selected, focus) -> {
            var entry = tile.entry;
            var wrapper = new JPanel(new BorderLayout(12, 0));
            wrapper.setBorder(new EmptyBorder(8, 12, 8, 12));
            wrapper.setBackground(selected ? DesktopTheme.SELECTED : index % 2 == 0 ? DesktopTheme.INSET : DesktopTheme.PANEL);
            JLabel icon = tile.icon == null ? new JLabel("★", SwingConstants.CENTER) : new JLabel(tile.icon);
            icon.setForeground(DesktopTheme.ACCENT);
            icon.setPreferredSize(new java.awt.Dimension(54, 54));
            wrapper.add(icon, BorderLayout.WEST);
            var body = new JPanel(new BorderLayout());
            body.setOpaque(false);
            JLabel label = new JLabel(entry.name().isBlank() ? "Conquista " + entry.id() : entry.name());
            label.putClientProperty("html.disable", true);
            label.setFont(label.getFont().deriveFont(Font.BOLD, 14f));
            body.add(label, BorderLayout.NORTH);
            var description = text(entry.description(), 2);
            description.setOpaque(false);
            description.setMargin(new java.awt.Insets(3, 0, 0, 0));
            description.setForeground(DesktopTheme.MUTED);
            body.add(description);
            wrapper.add(body);
            String status = entry.unlocked() == null ? "" : entry.unlocked() ? " · Desbloqueada" : " · Bloqueada";
            JLabel points = new JLabel(entry.score() + " G" + status);
            points.setForeground(DesktopTheme.ACCENT);
            wrapper.add(points, BorderLayout.EAST);
            return wrapper;
        });
        list.addListSelectionListener(event -> {
            Tile selected = list.getSelectedValue();
            list.setToolTipText(selected == null ? null : selected.entry.description().replace("<", "＜"));
        });
        panel.add(new JScrollPane(list));
        load = primary("Abrir conquistas…", this::choose);
        load.setEnabled(false);
        panel.add(row(load), BorderLayout.SOUTH);
    }

    void select(GameEntry selected) {
        if (game != null && game.titleId.equals(selected.titleId)) { heading.setText(selected.displayName()); return; }
        game = selected;
        heading.setText(selected.displayName());
        heading.putClientProperty("html.disable", true);
        model.clear();
        summary.setText("Abra um arquivo .spa do jogo ou um .gpd do seu perfil para ver as conquistas.");
        load.setEnabled(true);
        String saved = settings.get(selected.titleId, "");
        if (!saved.isEmpty()) read(selected, Path.of(saved), false);
    }

    private void choose() {
        GameEntry selected = game;
        Path source = app.choose("Abrir arquivo de conquistas (.spa ou .gpd)", JFileChooser.FILES_ONLY);
        if (source != null && selected != null) read(selected, source, true);
    }

    private void read(GameEntry selected, Path path, boolean remember) {
        app.<View>run("Leitura das conquistas", false, false, task -> {
            var data = XboxGameData.read(path, selected.titleId);
            var tiles = data.achievements().stream().map(item -> new Tile(item, GameImages.icon(item.image(), 52, 52))).toList();
            return new View(data, tiles, GameImages.icon(data.icon(), 152, 110));
        }, result -> {
            if (remember) settings.put(selected.titleId, path.toString());
            if (result.title != null) titleIcon.accept(selected.titleId, result.title);
            if (game == null || !game.titleId.equals(selected.titleId)) return;
            model.clear();
            model.addAll(result.tiles);
            long total = result.tiles.stream().mapToLong(it -> it.entry.score()).sum();
            summary.setText(result.tiles.size() + (result.tiles.size() == 1 ? " conquista · " : " conquistas · ") + total + " G · "
                    + (result.source.catalog() ? "Catálogo do jogo" : "Registros disponíveis no perfil"));
        });
    }
}
