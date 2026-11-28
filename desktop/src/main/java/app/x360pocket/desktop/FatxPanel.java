package app.x360pocket.desktop;

import app.x360pocket.content.ContentCopier;
import app.x360pocket.content.CopyProgress;
import app.x360pocket.content.DirectoryContentSink;
import java.awt.BorderLayout;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import javax.swing.*;

import static app.x360pocket.desktop.DesktopApp.*;

final class FatxPanel {
    final JPanel panel;
    private final DesktopApp app;
    private final JTextField source = new JTextField();
    private final JComboBox<FatxVolume.Partition> partitions = new JComboBox<>();
    private final DefaultListModel<FatxVolume.Entry> entries = new DefaultListModel<>();
    private final JList<FatxVolume.Entry> list = new JList<>(entries);
    private final JLabel location = new JLabel("Nenhum volume aberto");
    private Path device;
    private FatxVolume.Partition partition;
    private List<FatxVolume.Entry> directory = List.of();

    FatxPanel(DesktopApp app) {
        this.app = app;
        JPanel controls = form();
        field(controls, 0, "Dispositivo ou imagem", source, row(app.pick("Escolher imagem…", source, JFileChooser.FILES_ONLY),
                primary("Detectar FATX", () -> app.guarded(this::detect))));
        field(controls, 1, "Volume", partitions, button("Abrir volume", () -> app.guarded(this::openVolume)));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(34);
        var renderer = new DefaultListCellRenderer();
        renderer.putClientProperty("html.disable", true);
        list.setCellRenderer(renderer);
        JPanel browser = new JPanel(new BorderLayout(0, 8));
        browser.add(location, BorderLayout.NORTH);
        browser.add(new JScrollPane(list));
        browser.add(row(button("Abrir pasta", () -> app.guarded(this::openFolder)),
                button("Subir", () -> app.guarded(this::up)),
                button("Exportar seleção…", () -> app.guarded(this::export))), BorderLayout.SOUTH);
        panel = section("Volumes FATX", "Abra uma imagem de disco ou digite o caminho do dispositivo em /dev. Leitura apenas.",
                controls, browser);
    }

    private void detect() {
        Path selected = path(source, "Informe o caminho de uma imagem ou dispositivo de bloco.");
        app.<Detection>run("Detecção FATX", false, false, task -> {
            var real = selected.toRealPath();
            return new Detection(real, FatxVolume.discover(real));
        }, result -> {
            device = result.device;
            partition = null;
            entries.clear();
            location.setText("Selecione e abra um volume");
            partitions.setModel(new DefaultComboBoxModel<>(result.volumes.toArray(FatxVolume.Partition[]::new)));
        });
    }

    private record Detection(Path device, List<FatxVolume.Partition> volumes) {}

    private void openVolume() {
        var selected = (FatxVolume.Partition) partitions.getSelectedItem();
        if (selected == null) throw new IllegalArgumentException("Detecte os volumes FATX primeiro.");
        browse(device, selected, List.of());
    }

    private void openFolder() {
        FatxVolume.Entry entry = selection();
        if (!entry.folder()) throw new IllegalArgumentException("Selecione uma pasta.");
        if (directory.size() >= 64 || directory.stream().anyMatch(e -> e.cluster() == entry.cluster())) {
            throw new IllegalArgumentException("Ciclo ou limite de profundidade no volume FATX.");
        }
        List<FatxVolume.Entry> next = new ArrayList<>(directory);
        next.add(entry);
        browse(device, partition, List.copyOf(next));
    }

    private void up() {
        if (!directory.isEmpty()) browse(device, partition, directory.subList(0, directory.size() - 1));
    }

    private void browse(Path path, FatxVolume.Partition volume, List<FatxVolume.Entry> folders) {
        app.<List<FatxVolume.Entry>>run("Leitura FATX", false, false, task -> {
            try (var reader = new FatxVolume(path, volume)) {
                long cluster = folders.isEmpty() ? reader.root() : folders.get(folders.size() - 1).cluster();
                return reader.list(cluster);
            }
        }, result -> {
            partition = volume;
            directory = folders;
            location.setText(volume.name() + "   ·   /" + String.join("/", folders.stream().map(FatxVolume.Entry::name).toList()));
            entries.clear();
            entries.addAll(result);
        });
    }

    private FatxVolume.Entry selection() {
        var selected = list.getSelectedValue();
        if (selected == null || partition == null) throw new IllegalArgumentException("Selecione um arquivo ou uma pasta FATX.");
        return selected;
    }

    private void export() throws IOException {
        var selected = selection();
        var target = app.choose("Exportar para pasta local", JFileChooser.DIRECTORIES_ONLY);
        if (target == null) return;
        Path destination = TransferPanel.localDirectory(target);
        Path path = device;
        FatxVolume.Partition volume = partition;
        app.run("Exportação FATX", true, true, task -> {
            try (var reader = new FatxVolume(path, volume)) {
                var progress = new CopyProgress() {
                    @Override public void onBytes(long done, long total) { task.update("Exportando " + selected.name(), done, total); }
                    @Override public boolean isCancelled() { return task.cancelled(); }
                };
                extract(reader, selected, destination, progress);
                return destination.resolve(selected.name());
            }
        }, result -> JOptionPane.showMessageDialog(app.frame, text("Exportado para " + result, 3), "Exportação FATX",
                JOptionPane.INFORMATION_MESSAGE));
    }

    private static void extract(FatxVolume reader, FatxVolume.Entry selected, Path parent, CopyProgress progress)
            throws IOException {
        var sink = new DirectoryContentSink(parent);
        if (!selected.folder()) {
            try (var input = reader.open(selected)) {
                ContentCopier.copy(input, selected.length(), sink, selected.name(), progress);
            }
            return;
        }
        Path folder = Files.createDirectory(parent.resolve(selected.name()));
        try {
            copyFolder(reader, selected, folder, progress, new HashSet<>(), 0);
        } catch (IOException | RuntimeException error) {
            try (var paths = Files.walk(folder)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            } catch (IOException cleanup) {
                error.addSuppressed(cleanup);
            }
            throw error;
        }
    }

    private static void copyFolder(FatxVolume reader, FatxVolume.Entry folder, Path target, CopyProgress progress,
                                   HashSet<Long> visited, int depth) throws IOException {
        if (depth > 64 || !visited.add(folder.cluster()) || visited.size() > 100_000) {
            throw new IOException("Ciclo ou limite de pastas FATX.");
        }
        if (progress.isCancelled()) throw new IOException("Exportação FATX cancelada.");
        var sink = new DirectoryContentSink(target);
        for (var entry : reader.list(folder.cluster())) {
            if (progress.isCancelled()) throw new IOException("Exportação FATX cancelada.");
            if (entry.folder()) {
                copyFolder(reader, entry, Files.createDirectory(target.resolve(entry.name())), progress, visited, depth + 1);
            } else {
                try (var input = reader.open(entry)) {
                    ContentCopier.copy(input, entry.length(), sink, entry.name(), progress);
                }
            }
        }
    }
}
