package app.x360pocket.desktop;

import app.x360pocket.content.*;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.event.HierarchyEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.prefs.Preferences;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.border.EmptyBorder;

import static app.x360pocket.desktop.DesktopApp.*;

final class ContentPanel {
    final JPanel panel;
    private final DesktopApp app;
    private final Preferences names;
    private final Preferences covers;
    private final TitleNames builtIn = TitleNames.builtIn();
    private final ContentScanner.Cache scanCache = new ContentScanner.Cache();
    private final Map<String, ImageIcon> imageCache = new java.util.LinkedHashMap<>(256, .75f, true);
    private final JTextField folder = new JTextField();
    private final JTextField search = new JTextField();
    private final JComboBox<String> category = new JComboBox<>(
            new String[]{"Todas", "Jogos", "DLCs", "Atualizações", "Marketplace", "Não identificado"});
    private final JComboBox<String> sizeFilter = new JComboBox<>(new String[]{"Qualquer tamanho", "Até 1 GiB", "Acima de 1 GiB"});
    private final JComboBox<String> activityFilter = new JComboBox<>(new String[]{"Todos os títulos", "Favoritos", "Recentes"});
    private final JLabel summary = new JLabel("Escolha a pasta Content ou 0000000000000000.");
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private final DefaultListModel<GameEntry> tiles = new DefaultListModel<>();
    private final JList<GameEntry> gallery = new JList<>(tiles);
    private final JComboBox<String> viewMode = new JComboBox<>(new String[]{"Lista", "Ícones"});
    private final CardLayout views = new CardLayout();
    private final JPanel collection = new JPanel(views);
    private final JTabbedPane libraryTabs = new JTabbedPane();
    private final AchievementsPanel achievements;
    private final JComboBox<MountedDrives.Drive> drives = new JComboBox<>();
    private List<MountedDrives.Drive> detected = List.of();
    private Map<String, ImageIcon> art = new HashMap<>();
    private final Map<String, ImageIcon> titleIcons = new HashMap<>();
    private boolean detecting;
    private List<ContentItem> scanned = List.of();
    private List<GameEntry> games = List.of();
    private Path root;

    private record Row(GameEntry game, ContentItem item) {}
    private record Scan(Path root, ContentScanner.ScanResult result, Map<String, ImageIcon> art) {}

    ContentPanel(DesktopApp app) {
        this.app = app;
        names = app.settings.node("title-names");
        covers = app.settings.node("cover-files");
        achievements = new AchievementsPanel(app, app.settings.node("achievement-files"), (id, icon) -> {
            titleIcons.put(id, icon);
            gallery.repaint();
        });
        JPanel controls = form();
        drives.setPrototypeDisplayValue(new MountedDrives.Drive(Path.of("Disco conectado"), true, Path.of("Content")));
        drives.setRenderer(new DefaultListCellRenderer() {
            @Override public java.awt.Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean selected, boolean focus) {
                putClientProperty("html.disable", true);
                return super.getListCellRendererComponent(list, value == null ? "Nenhum HD detectado" : value,
                        index, selected, focus);
            }
        });
        field(controls, 0, "HDs conectados", drives, button("Abrir HD", () -> app.guarded(this::openDrive)));
        field(controls, 1, "Pasta de conteúdo", folder,
                row(app.pick("Escolher…", folder, JFileChooser.DIRECTORIES_ONLY),
                        primary("Carregar jogos", () -> app.guarded(this::scan))));
        field(controls, 2, "Buscar jogo", search, row(category, viewMode));
        field(controls, 3, "Filtros", row(sizeFilter, activityFilter), null);
        sizeFilter.addActionListener(event -> filter());
        activityFilter.addActionListener(event -> filter());
        viewMode.getAccessibleContext().setAccessibleName("Visualização da biblioteca");
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { filter(); }
            @Override public void removeUpdate(DocumentEvent event) { filter(); }
            @Override public void changedUpdate(DocumentEvent event) { filter(); }
        });
        category.addActionListener(event -> filter());
        plainTable(table);
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(175);
        table.getColumnModel().getColumn(3).setPreferredWidth(200);

        JPanel library = new JPanel(new BorderLayout(0, 6));
        library.add(summary, BorderLayout.NORTH);
        configureGallery();
        collection.add(new JScrollPane(table), "Lista");
        collection.add(new JScrollPane(gallery), "Ícones");
        viewMode.setSelectedItem(app.settings.get("library-view", "Ícones"));
        views.show(collection, (String) viewMode.getSelectedItem());
        viewMode.addActionListener(event -> {
            String view = (String) viewMode.getSelectedItem();
            if ("Ícones".equals(view) && table.getSelectedRow() >= 0) {
                selectTile(model.rows.get(table.getSelectedRow()).game.titleId);
            } else if ("Lista".equals(view) && gallery.getSelectedValue() != null) {
                String title = gallery.getSelectedValue().titleId;
                table.clearSelection();
                for (int i = 0; i < model.rows.size(); i++) {
                    if (model.rows.get(i).game.titleId.equals(title)) table.addRowSelectionInterval(i, i);
                }
            }
            app.settings.put("library-view", view);
            views.show(collection, view);
        });
        library.add(collection);
        JPanel actions = new JPanel(new java.awt.GridLayout(0, 1, 0, 3));
        actions.add(row(primary("Ver conquistas", () -> app.guarded(() -> {
                    achievements.select(selection().get(0).game);
                    libraryTabs.setSelectedComponent(achievements.panel);
                })),
                button("Escolher capa…", () -> app.guarded(this::chooseCover)),
                button("Detalhes", () -> app.guarded(this::details)),
                button("Alternar favorito", () -> app.guarded(this::toggleFavorite)),
                button("Editar nome", () -> app.guarded(this::rename))));
        actions.add(row(
                button("Importar pacotes…", () -> app.guarded(this::prepareImport)),
                button("Exportar seleção…", () -> app.guarded(this::export))));
        library.add(actions, BorderLayout.SOUTH);
        libraryTabs.addTab("Jogos", library);
        libraryTabs.addTab("Conquistas", achievements.panel);
        libraryTabs.addChangeListener(event -> {
            if (libraryTabs.getSelectedComponent() != achievements.panel) return;
            List<Row> selected = selectedRows();
            if (!selected.isEmpty()) achievements.select(selected.get(0).game);
        });
        panel = section("Minha biblioteca", "Escolha um HD ou uma pasta para explorar seus jogos e conquistas.",
                controls, libraryTabs);
        var refresh = new Timer(3000, event -> detectDrives());
        panel.addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
            if (panel.isShowing()) { refresh.start(); detectDrives(); }
            else refresh.stop();
        });
    }

    private void detectDrives() {
        if (detecting || Boolean.getBoolean("set360x.tests.ignoreMountedDrives")) return;
        detecting = true;
        new SwingWorker<List<MountedDrives.Drive>, Void>() {
            @Override protected List<MountedDrives.Drive> doInBackground() throws IOException {
                return MountedDrives.discover();
            }
            @Override protected void done() {
                detecting = false;
                try {
                    var found = get();
                    if (!found.equals(detected)) {
                        var selected = drives.getSelectedItem();
                        detected = found;
                        drives.setModel(new DefaultComboBoxModel<>(found.toArray(MountedDrives.Drive[]::new)));
                        if (found.contains(selected)) drives.setSelectedItem(selected);
                    }
                    if (panel.isShowing() && !app.busy() && folder.getText().isBlank()) {
                        var libraries = found.stream().filter(drive -> drive.library() != null).toList();
                        if (libraries.size() == 1) loadDrive(libraries.get(0));
                    }
                } catch (java.util.concurrent.ExecutionException ignored) {
                    drives.setToolTipText("Não foi possível consultar as unidades do sistema.");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }.execute();
    }

    private void openDrive() {
        if (!(drives.getSelectedItem() instanceof MountedDrives.Drive drive)) {
            throw new IllegalArgumentException("Conecte um HD ou escolha uma pasta.");
        }
        loadDrive(drive);
    }

    private void loadDrive(MountedDrives.Drive drive) {
        Path selected = drive.library() == null ? drive.mount() : drive.library();
        folder.setText(selected.toString());
        scan(selected);
    }

    private void configureGallery() {
        gallery.setLayoutOrientation(JList.HORIZONTAL_WRAP);
        gallery.setVisibleRowCount(-1);
        gallery.setFixedCellWidth(176);
        gallery.setFixedCellHeight(152);
        gallery.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        gallery.setCellRenderer((list, game, index, selected, focus) -> {
            JPanel card = new JPanel(new BorderLayout(0, 4));
            card.setBorder(new EmptyBorder(7, 9, 8, 9));
            card.setBackground(selected ? DesktopTheme.SELECTED : DesktopTheme.INSET);
            ImageIcon image = art.getOrDefault(game.titleId, titleIcons.get(game.titleId));
            JLabel picture = image == null ? new JLabel("◈", SwingConstants.CENTER) : new JLabel(image);
            picture.setFont(picture.getFont().deriveFont(Font.BOLD, 45f));
            picture.setForeground(DesktopTheme.ACCENT);
            picture.setOpaque(true);
            picture.setBackground(DesktopTheme.CONTROL);
            picture.setPreferredSize(new Dimension(152, 110));
            card.add(picture);
            JLabel caption = new JLabel(game.displayName(), SwingConstants.CENTER);
            caption.putClientProperty("html.disable", true);
            caption.setForeground(selected ? DesktopTheme.ACCENT : DesktopTheme.TEXT);
            card.add(caption, BorderLayout.SOUTH);
            return card;
        });
        gallery.addListSelectionListener(event -> {
            GameEntry selected = gallery.getSelectedValue();
            gallery.setToolTipText(selected == null ? null : selected.displayName().replace("<", "＜"));
        });
    }

    private void chooseCover() {
        GameEntry selected = selection().get(0).game;
        Path chosen = app.choose("Escolher capa (PNG ou JPEG)", JFileChooser.FILES_ONLY);
        if (chosen == null) return;
        app.<ImageIcon>run("Leitura da capa", false, false, task -> GameImages.cover(chosen), image -> {
            covers.put(selected.titleId, chosen.toString());
            art.put(selected.titleId, image);
            gallery.repaint();
        });
    }

    private void scan() {
        Path selected = path(folder, "Escolha a pasta de conteúdo.");
        scan(selected);
    }

    private void scan(Path selected) {
        app.<Scan>run("Varredura de conteúdo", true, true, task -> {
            Path real = TransferPanel.localDirectory(selected);
            FileTreeNode base = (FileTreeNode) ContentScanner.locateRoot(new FileTreeNode(real));
            ScanListener listener = new ScanListener() {
                @Override public void onProgress(long count, String path) {
                    task.update(count + " arquivo(s) · " + path, 0, 0);
                }
                @Override public boolean isCancelled() { return task.cancelled(); }
            };
            var scanned = ContentScanner.scan(base, listener, scanCache);
            task.update("Carregando miniaturas…", 0, 0);
            return new Scan(base.path(), scanned, artwork(base.path(), scanned.items, task::cancelled));
        }, scan -> {
            root = scan.root;
            scanned = scan.result.items;
            art = scan.art;
            rebuild();
            summary.setText(games.size() + " títulos · " + scanned.size() + " arquivos · "
                    + scan.result.filesAnalyzed + " cabeçalhos lidos"
                    + (Files.isWritable(root) ? "" : " · somente leitura"));
            summary.setToolTipText(root.toString());
        });
    }

    private Map<String, ImageIcon> artwork(Path base, List<ContentItem> items,
                                           java.util.function.BooleanSupplier cancelled) throws IOException {
        Map<String, ImageIcon> result = new HashMap<>();
        var checkedCovers = new java.util.HashSet<String>();
        var preferred = new ArrayList<>(items);
        preferred.sort(java.util.Comparator.comparing(item -> item.category() != Category.GAME));
        for (var item : preferred) {
            if (cancelled.getAsBoolean()) throw new IOException("Carregamento da biblioteca cancelado.");
            String id = item.groupTitleId();
            if (item.header == null || result.containsKey(id)) continue;
            String cover = checkedCovers.add(id) ? covers.get(id, "") : "";
            ImageIcon icon = null;
            if (!cover.isEmpty()) {
                try { icon = cachedImage(Path.of(cover), true); } catch (IOException | IllegalArgumentException ignored) {}
            }
            if (icon == null) {
                try { icon = cachedImage(sourceFile(base, item.path), false); } catch (IOException ignored) {}
            }
            if (icon != null) result.put(id, icon);
        }
        return result;
    }

    private ImageIcon cachedImage(Path file, boolean cover) throws IOException {
        String revision = new FileTreeNode(file).revision();
        String key = revision == null ? null : cover + "\n" + revision;
        if (key != null && imageCache.containsKey(key)) return imageCache.get(key);
        ImageIcon image = cover ? GameImages.cover(file) : GameImages.thumbnail(file);
        if (key != null) {
            imageCache.put(key, image);
            if (imageCache.size() > 256) imageCache.remove(imageCache.keySet().iterator().next());
        }
        return image;
    }

    private void rebuild() {
        Map<String, String> manual = new HashMap<>();
        for (ContentItem item : scanned) {
            String id = item.groupTitleId();
            if (id != null && !manual.containsKey(id)) manual.put(id, names.get(id, ""));
        }
        games = ContentIndex.build(scanned, builtIn, manual);
        filter();
    }

    private void filter() {
        List<Row> rows = new ArrayList<>();
        List<GameEntry> visibleGames = new ArrayList<>();
        int filter = category.getSelectedIndex();
        var matched = new ArrayList<>(ContentIndex.filter(games, search.getText()));
        if (activityFilter.getSelectedIndex() == 2) {
            matched.sort(java.util.Comparator.comparingLong((GameEntry g) ->
                    app.settings.node("recent-games").getLong(g.titleId, 0)).reversed());
        }
        for (GameEntry game : matched) {
            if (activityFilter.getSelectedIndex() == 1 && !app.settings.node("favorite-games").getBoolean(game.titleId, false)) continue;
            if (activityFilter.getSelectedIndex() == 2 && app.settings.node("recent-games").getLong(game.titleId, 0) == 0) continue;
            int before = rows.size();
            for (ContentItem item : game.items) {
                int type = item.header == null ? 5 : item.category().ordinal() + 1;
                boolean sizeMatches = switch (sizeFilter.getSelectedIndex()) {
                    case 1 -> item.totalBytes() >= 0 && item.totalBytes() <= (1L << 30);
                    case 2 -> item.totalBytes() > (1L << 30);
                    default -> true;
                };
                if ((filter == 0 || type == filter) && sizeMatches) rows.add(new Row(game, item));
            }
            if (rows.size() > before) visibleGames.add(game);
        }
        model.rows = rows;
        model.fireTableDataChanged();
        GameEntry selected = gallery.getSelectedValue();
        tiles.clear();
        tiles.addAll(visibleGames);
        if (selected != null) selectTile(selected.titleId);
    }

    private void selectTile(String id) {
        for (int i = 0; i < tiles.size(); i++) {
            if (id.equals(tiles.get(i).titleId)) { gallery.setSelectedIndex(i); return; }
        }
    }

    private List<Row> selectedRows() {
        if ("Ícones".equals(viewMode.getSelectedItem())) {
            List<GameEntry> games = gallery.getSelectedValuesList();
            return model.rows.stream().filter(row -> games.contains(row.game)).toList();
        }
        return Arrays.stream(table.getSelectedRows()).mapToObj(model.rows::get).toList();
    }

    private List<Row> selection() {
        List<Row> selected = selectedRows();
        if (selected.isEmpty()) throw new IllegalArgumentException("Selecione pelo menos um item da biblioteca.");
        return selected;
    }

    private void details() {
        Row row = selection().get(0);
        app.settings.node("recent-games").putLong(row.game.titleId, System.currentTimeMillis());
        ContentItem item = row.item;
        String details = row.game.displayName() + " · " + row.game.titleId + " · " + row.game.nameSource.label()
                + "\n" + item.path + "\n" + item.totalBytes() + " bytes\n" + item.state;
        if (item.header != null) {
            details += "\n" + item.header.magic + " · " + item.header.kindLabel() + "\nSHA-1 do cabeçalho: "
                    + item.header.hashStatus;
        }
        if (item.duplicateOf != null) details += "\nDuplicado de: " + item.duplicateOf;
        if (!item.notes.isEmpty()) details += "\n" + String.join("\n", item.notes);
        show("Detalhes do conteúdo", details);
    }

    private void toggleFavorite() {
        var game = selection().get(0).game;
        var prefs = app.settings.node("favorite-games");
        boolean value = !prefs.getBoolean(game.titleId, false);
        prefs.putBoolean(game.titleId, value);
        filter();
        summary.setText(game.displayName() + (value ? " adicionado aos favoritos." : " removido dos favoritos."));
    }

    private void rename() throws Exception {
        GameEntry game = selection().get(0).game;
        String name = JOptionPane.showInputDialog(app.frame, "Nome para " + game.titleId + " (vazio restaura o nome original)",
                names.get(game.titleId, ""));
        if (name == null) return;
        if (name.strip().isEmpty()) names.remove(game.titleId);
        else names.put(game.titleId, name.strip());
        names.flush();
        rebuild();
    }

    private record Candidate(Path file, long size, ImportPlan plan) {}
    private record Copy(Path file, long size, String relative, boolean god) {}
    private record ExportReview(List<Copy> copies, long bytes, long free, List<String> conflicts) {}
    private record Batch(int copied, List<String> messages, boolean cancelled) {}

    private void prepareImport() {
        Path destination = root;
        if (destination == null) throw new IllegalArgumentException("Abra um HD ou carregue a pasta de destino primeiro.");
        JFileChooser picker = new JFileChooser();
        picker.setDialogTitle("Escolher pacotes STFS");
        picker.setMultiSelectionEnabled(true);
        if (picker.showOpenDialog(app.frame) != JFileChooser.APPROVE_OPTION) return;
        List<Path> selected = Arrays.stream(picker.getSelectedFiles()).map(java.io.File::toPath).toList();
        if (selected.isEmpty() && picker.getSelectedFile() != null) {
            selected = List.of(picker.getSelectedFile().toPath());
        }
        if (selected.isEmpty()) throw new IllegalArgumentException("Escolha um ou mais pacotes STFS.");
        List<Path> packages = selected;
        app.<List<Candidate>>run("Leitura de pacotes", false, false, task -> {
            List<Candidate> candidates = new ArrayList<>();
            for (Path choice : packages) {
                Path file = TransferPanel.localSource(choice);
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Escolha arquivos de pacote individuais.");
                }
                try (var stream = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                    byte[] data = stream.readNBytes(StfsHeaderParser.READ_BYTES);
                    var parsed = StfsHeaderParser.parse(data, data.length);
                    ImportPlan plan = ImportPlanner.plan(file.getFileName().toString(), parsed.header(), true);
                    candidates.add(new Candidate(file, Files.size(file), plan));
                }
            }
            return candidates;
        }, candidates -> review(destination, candidates));
    }

    private void review(Path destination, List<Candidate> candidates) {
        List<Copy> copies = new ArrayList<>();
        List<String> review = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (candidate.plan.confidence == ImportPlan.Confidence.CONFIDENT) {
                boolean god = candidate.plan.destRelative.contains("/00007000/");
                copies.add(new Copy(candidate.file, candidate.size, candidate.plan.destRelative, god));
                review.add(candidate.plan.destRelative + (god ? " + pasta .data" : ""));
            } else {
                review.add(candidate.file.getFileName() + " · " + String.join(" ", candidate.plan.reasons));
            }
        }
        if (copies.isEmpty()) {
            show("Revisão da importação", String.join("\n", review));
            return;
        }
        if (app.confirm("Importar " + copies.size() + " pacote(s)",
                destination + "\n\n" + String.join("\n", review))) {
            copy("Importação de conteúdo", destination, copies, true);
        }
    }

    private void export() throws IOException {
        List<Row> selected = selection();
        Path target = app.choose("Pasta para exportação", JFileChooser.DIRECTORIES_ONLY);
        if (target == null) return;
        Path destination = TransferPanel.localDirectory(target);
        Path source = root;
        app.<ExportReview>run("Preparação da exportação", false, false, task -> {
            List<Copy> copies = new ArrayList<>();
            List<String> conflicts = new ArrayList<>();
            var names = new java.util.HashSet<String>();
            long bytes = 0;
            for (Row row : selected) {
                ContentItem item = row.item;
                ImportPlan plan = ImportPlanner.plan(item.fileName, item.header, true);
                boolean god = item.header != null && item.header.contentType == 0x7000;
                if (plan.confidence != ImportPlan.Confidence.CONFIDENT || (!god && item.dataFileCount > 0)) {
                    throw new IOException("Pacote indisponível para exportação: " + item.fileName
                            + "\n" + String.join(" ", plan.reasons));
                }
                copies.add(new Copy(sourceFile(source, item.path), item.sizeBytes, plan.destRelative, god));
                bytes = Math.addExact(bytes, item.totalBytes());
                Path finalPath = destination.resolve(destinationPath(destination, plan.destRelative));
                if (!names.add(finalPath.toString().toLowerCase(java.util.Locale.ROOT))
                        || Files.exists(finalPath, LinkOption.NOFOLLOW_LINKS)
                        || (god && Files.exists(finalPath.resolveSibling(finalPath.getFileName() + ".data"),
                                LinkOption.NOFOLLOW_LINKS))) conflicts.add(plan.destRelative);
            }
            return new ExportReview(copies, bytes, Files.getFileStore(destination).getUsableSpace(), conflicts);
        }, review -> {
            String message = "Origem · " + source + "\nDestino · " + destination
                    + "\n" + review.copies.size() + " pacote(s) · " + review.bytes + " bytes"
                    + "\nEspaço livre · " + review.free + " bytes"
                    + "\n\nEstrutura por Title ID e tipo\n"
                    + String.join("\n", review.copies.stream().limit(30).map(copy -> copy.relative).toList())
                    + (review.copies.size() > 30 ? "\nMais " + (review.copies.size() - 30) + " pacote(s)." : "")
                    + "\n" + review.conflicts.size() + " conflito(s). Os existentes serão preservados."
                    + (review.conflicts.isEmpty() ? "" : "\n" + String.join("\n",
                            review.conflicts.subList(0, Math.min(10, review.conflicts.size()))));
            if (review.conflicts.isEmpty() && review.bytes > review.free) app.error(message + "\nEspaço insuficiente.");
            else if (app.confirm("Revisar exportação", message)) copy("Exportação de conteúdo", destination, review.copies, false);
        });
    }

    private void copy(String operation, Path destination, List<Copy> copies, boolean rescan) {
        app.<Batch>run(operation, true, false, task -> {
            DirectoryContentSink sink = new DirectoryContentSink(destination);
            List<String> messages = new ArrayList<>();
            int completed = 0;
            for (Copy copy : copies) {
                if (task.cancelled()) break;
                try {
                    String relative = destinationPath(destination, copy.relative);
                    CopyProgress progress = new CopyProgress() {
                        @Override public void onBytes(long done, long total) {
                            task.update(copy.file.getFileName().toString(), done, total);
                        }
                        @Override public boolean isCancelled() { return task.cancelled(); }
                    };
                    if (copy.god) {
                        GodContentSet.copy(copy.file, destination, relative, progress);
                    } else {
                        try (var input = Files.newInputStream(copy.file, LinkOption.NOFOLLOW_LINKS)) {
                            ContentCopier.copy(input, copy.size, sink, relative, progress);
                        }
                    }
                    completed++;
                    messages.add("Verificado por SHA-256 · " + relative);
                } catch (IOException e) {
                    messages.add(copy.relative + " · " + e.getMessage());
                }
            }
            return new Batch(completed, messages, task.cancelled());
        }, result -> {
            String count = result.copied + " de " + copies.size() + " copiado(s)"
                    + (result.cancelled ? " · cancelado" : "");
            app.record(operation, count);
            show(operation, count + "\n\n" + String.join("\n", result.messages));
            if (rescan && result.copied > 0) scan(destination);
        });
    }

    private static Path sourceFile(Path root, String relative) throws IOException {
        String[] parts = relative.split("/");
        if (parts.length != 3) throw new IOException("Caminho de conteúdo inválido: " + relative);
        Path typeFolder = existingFolder(existingFolder(root, parts[0]), parts[1]);
        Path file = typeFolder.resolve(parts[2]);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Arquivo ausente. Refaça a varredura: " + relative);
        }
        return file;
    }

    private static String destinationPath(Path root, String relative) throws IOException {
        String[] parts = relative.split("/");
        Path title = existingFolder(root, parts[0]);
        Path type = Files.exists(title, LinkOption.NOFOLLOW_LINKS) ? existingFolder(title, parts[1]) : title.resolve(parts[1]);
        return title.getFileName() + "/" + type.getFileName() + "/" + parts[2];
    }

    private static Path existingFolder(Path parent, String name) throws IOException {
        Path selected = null;
        try (var children = Files.newDirectoryStream(parent, p -> name.equalsIgnoreCase(p.getFileName().toString()))) {
            for (Path path : children) {
                if (selected != null || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Pasta inválida ou ambígua: " + parent.resolve(name));
                }
                selected = path;
            }
        }
        return selected == null ? parent.resolve(name) : selected;
    }

    private void show(String title, String message) {
        JOptionPane.showMessageDialog(app.frame, new JScrollPane(text(message, 10)), title, JOptionPane.INFORMATION_MESSAGE);
    }

    private static final class Model extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private final String[] columns = {"Título", "Title ID", "Categoria", "Arquivo", "Estado"};
        private List<Row> rows = List.of();
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public Object getValueAt(int index, int column) {
            Row row = rows.get(index);
            return switch (column) {
                case 0 -> row.game.displayName();
                case 1 -> row.game.titleId;
                case 2 -> row.item.header == null ? "Não identificado" : row.item.category().label();
                case 3 -> row.item.fileName;
                default -> row.item.state.label();
            };
        }
    }
}
