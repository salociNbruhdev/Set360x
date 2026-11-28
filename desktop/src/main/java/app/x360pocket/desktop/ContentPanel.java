package app.x360pocket.desktop;

import app.x360pocket.content.*;
import java.awt.BorderLayout;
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

import static app.x360pocket.desktop.DesktopApp.*;

final class ContentPanel {
    final JPanel panel;
    private final DesktopApp app;
    private final Preferences names;
    private final TitleNames builtIn = TitleNames.builtIn();
    private final JTextField folder = new JTextField();
    private final JTextField search = new JTextField();
    private final JComboBox<String> category = new JComboBox<>(
            new String[]{"Todas", "Jogos", "DLCs", "Atualizações", "Marketplace", "Não identificado"});
    private final JLabel summary = new JLabel("Escolha a pasta Content ou 0000000000000000.");
    private final Model model = new Model();
    private final JTable table = new JTable(model);
    private List<ContentItem> scanned = List.of();
    private List<GameEntry> games = List.of();
    private Path root;

    private record Row(GameEntry game, ContentItem item) {}
    private record Scan(Path root, ContentScanner.ScanResult result) {}

    ContentPanel(DesktopApp app) {
        this.app = app;
        names = app.settings.node("title-names");
        JPanel controls = form();
        field(controls, 0, "Pasta de conteúdo", folder,
                row(app.pick("Escolher…", folder, JFileChooser.DIRECTORIES_ONLY),
                        primary("Varrer", () -> app.guarded(this::scan))));
        field(controls, 1, "Nome ou Title ID", search, category);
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
        library.add(new JScrollPane(table));
        library.add(row(button("Detalhes", () -> app.guarded(this::details)),
                button("Editar nome", () -> app.guarded(this::rename)),
                button("Importar pacotes…", () -> app.guarded(this::prepareImport)),
                button("Exportar seleção…", () -> app.guarded(this::export))), BorderLayout.SOUTH);
        panel = section("Biblioteca de conteúdo", "Organize jogos, DLCs e atualizações a partir dos cabeçalhos STFS.",
                controls, library);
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
            return new Scan(base.path(), ContentScanner.scan(base, listener));
        }, scan -> {
            root = scan.root;
            scanned = scan.result.items;
            rebuild();
            summary.setText(scanned.size() + " item(ns) · " + scan.result.unexpected.size()
                    + " caminho(s) fora do padrão · " + root);
            summary.setToolTipText(root.toString());
        });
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
        int filter = category.getSelectedIndex();
        for (GameEntry game : ContentIndex.filter(games, search.getText())) {
            for (ContentItem item : game.items) {
                int type = item.header == null ? 5 : item.category().ordinal() + 1;
                if (filter == 0 || type == filter) rows.add(new Row(game, item));
            }
        }
        model.rows = rows;
        model.fireTableDataChanged();
    }

    private List<Row> selection() {
        List<Row> selected = Arrays.stream(table.getSelectedRows()).mapToObj(model.rows::get).toList();
        if (selected.isEmpty()) throw new IllegalArgumentException("Selecione pelo menos um item da biblioteca.");
        return selected;
    }

    private void details() {
        Row row = selection().get(0);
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
    private record Batch(int copied, List<String> messages, boolean cancelled) {}

    private void prepareImport() {
        Path destination = root;
        if (destination == null) throw new IllegalArgumentException("Faça a varredura da pasta de destino primeiro.");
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
        app.<List<Copy>>run("Preparação da exportação", false, false, task -> {
            List<Copy> copies = new ArrayList<>();
            for (Row row : selected) {
                ContentItem item = row.item;
                ImportPlan plan = ImportPlanner.plan(item.fileName, item.header, true);
                boolean god = item.header != null && item.header.contentType == 0x7000;
                if (plan.confidence != ImportPlan.Confidence.CONFIDENT || (!god && item.dataFileCount > 0)) {
                    throw new IOException("Pacote indisponível para exportação: " + item.fileName
                            + "\n" + String.join(" ", plan.reasons));
                }
                copies.add(new Copy(sourceFile(source, item.path), item.sizeBytes, plan.destRelative, god));
            }
            return copies;
        }, copies -> copy("Exportação de conteúdo", destination, copies, false));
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
                default -> row.item.state;
            };
        }
    }
}
