package app.x360pocket.desktop;

import app.x360pocket.transfer.DiagnosticReport;
import app.x360pocket.transfer.FileAudit;
import app.x360pocket.transfer.LocalEndpoint;
import java.awt.BorderLayout;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import javax.swing.*;

import static app.x360pocket.desktop.DesktopApp.*;

final class ToolsPanel {
    final JPanel panel;
    private final DesktopApp app;
    private final JTextField source = new JTextField();
    private final JTextField destination = new JTextField();
    private final JTextField expected = new JTextField();
    private final JTextArea report = text("", 0);

    ToolsPanel(DesktopApp app) {
        this.app = app;
        JPanel controls = form();
        field(controls, 0, "Biblioteca ou arquivo", source, app.pick("Escolher origem…", source, JFileChooser.FILES_AND_DIRECTORIES));
        field(controls, 1, "Pasta de destino", destination, app.pick("Escolher destino…", destination, JFileChooser.DIRECTORIES_ONLY));
        field(controls, 2, "SHA-256 esperado", expected, button("Verificar arquivo", () -> app.guarded(this::verifyFile)));
        field(controls, 3, "", row(button("Comparar pastas", () -> app.guarded(() -> compare(false))),
                button("Conferir pastas por SHA-256", () -> app.guarded(() -> compare(true))),
                button("Encontrar duplicados", () -> app.guarded(this::duplicates))), null);
        field(controls, 4, "", row(button("Inspecionar temporários GOD", () -> app.guarded(this::temporary)),
                button("Exportar diagnóstico…", () -> app.guarded(this::diagnostics))), null);
        panel = section("Ferramentas", "Inspecione arquivos e bibliotecas antes de copiar ou reorganizar.", controls,
                new JScrollPane(report));
    }

    private void compare(boolean verify) throws IOException {
        Path left = TransferPanel.localDirectory(path(source, "Escolha a biblioteca."));
        Path right = TransferPanel.localDirectory(path(destination, "Escolha a pasta de destino."));
        app.run("Comparação de pastas", true, false,
                task -> FileAudit.compare(new LocalEndpoint(left), new LocalEndpoint(right), verify, task::cancelled),
                report::setText);
    }

    private void duplicates() throws IOException {
        Path folder = TransferPanel.localDirectory(path(source, "Escolha a pasta a inspecionar."));
        app.run("Busca de duplicados", true, false,
                task -> FileAudit.duplicates(new LocalEndpoint(folder), task::cancelled), report::setText);
    }

    private void verifyFile() throws IOException {
        Path file = TransferPanel.localSource(path(source, "Escolha um arquivo."));
        if (!Files.isRegularFile(file)) throw new IOException("Escolha um arquivo para verificar.");
        String hash = expected.getText().strip();
        if (!hash.isEmpty() && !hash.matches("(?i)[0-9a-f]{64}")) throw new IOException("Informe um SHA-256 de 64 caracteres.");
        app.run("Verificação de arquivo", true, false, task -> {
            String calculated = FileAudit.sha256(new LocalEndpoint(file.getParent()), file.getFileName().toString(), task::cancelled);
            return calculated + (hash.isEmpty() ? "" : "\n" + (hash.equalsIgnoreCase(calculated) ? "O SHA-256 confere." : "O SHA-256 diverge."));
        }, report::setText);
    }

    private record Temporary(Path path, long bytes, java.nio.file.attribute.FileTime modified) { }

    private void temporary() throws IOException {
        Path output = TransferPanel.localDirectory(path(destination, "Escolha a pasta de saída do conversor GOD."));
        app.<List<Temporary>>run("Inspeção de temporários GOD", true, false, task -> {
            var candidates = new java.util.ArrayList<Temporary>();
            long cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L;
            try (var files = Files.find(output, 6, (path, attributes) -> attributes.isDirectory()
                    && path.getFileName().toString().matches("\\.set360x-god-[0-9]+")
                    && attributes.lastModifiedTime().toMillis() < cutoff
                    && Files.isRegularFile(path.resolve("data/Data0000"), LinkOption.NOFOLLOW_LINKS))) {
                for (Path path : (Iterable<Path>) files::iterator) {
                    if (task.cancelled()) break;
                    long bytes;
                    try (var contents = Files.walk(path)) {
                        bytes = contents.filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                                .mapToLong(file -> file.toFile().length()).sum();
                    }
                    candidates.add(new Temporary(path, bytes, Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS)));
                }
            }
            return candidates;
        }, candidates -> {
            long bytes = candidates.stream().mapToLong(Temporary::bytes).sum();
            report.setText(candidates.size() + " temporário(s) com mais de 24 horas · " + bytes + " bytes\n"
                    + String.join("\n", candidates.stream().map(t -> t.path.toString()).toList()));
            if (candidates.isEmpty() || !app.confirm("Limpar temporários GOD",
                    "Remover os " + candidates.size() + " diretórios listados? Feche outras instâncias do conversor antes.")) return;
            app.run("Limpeza de temporários GOD", true, false, task -> {
                int removed = 0;
                for (Temporary entry : candidates) {
                    if (task.cancelled()) break;
                    if (!Files.isDirectory(entry.path, LinkOption.NOFOLLOW_LINKS)
                            || !Files.getLastModifiedTime(entry.path, LinkOption.NOFOLLOW_LINKS).equals(entry.modified)) continue;
                    try (var files = Files.walk(entry.path)) {
                        for (Path file : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(file);
                    }
                    removed++;
                }
                return removed;
            }, removed -> report.setText(removed + " temporário(s) removido(s)."));
        });
    }

    private void diagnostics() {
        JFileChooser picker = new JFileChooser();
        picker.setSelectedFile(new java.io.File("set360x-diagnostico.txt"));
        if (picker.showSaveDialog(app.frame) != JFileChooser.APPROVE_OPTION) return;
        Path target = picker.getSelectedFile().toPath();
        app.run("Exportar diagnóstico", false, false, task -> {
            var jobs = app.transfer.queue.snapshots().stream().map(job -> app.transfer.queue.snapshot(job.id)).toList();
            String output = DiagnosticReport.render(VERSION, System.getProperty("os.name"), jobs);
            Files.writeString(target, output, StandardOpenOption.CREATE_NEW);
            return "Diagnóstico salvo em " + target;
        }, report::setText);
    }
}
