package app.x360pocket.desktop;

import app.x360pocket.conversion.god.GodPackage;
import app.x360pocket.conversion.xdvdfs.DirectorySink;
import app.x360pocket.conversion.xdvdfs.ExtractionOptions;
import app.x360pocket.conversion.xdvdfs.FileChannelSource;
import app.x360pocket.conversion.xdvdfs.ImageSummary;
import app.x360pocket.conversion.xdvdfs.ProgressListener;
import app.x360pocket.conversion.xdvdfs.XdvdfsExtractor;
import java.awt.BorderLayout;
import java.awt.Font;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import javax.swing.*;

import static app.x360pocket.desktop.DesktopApp.*;

final class ConversionPanel {
    final JPanel panel;
    private final DesktopApp app;
    private final JTextField source = new JTextField();
    private final JTextField destination = new JTextField();
    private final JCheckBox trim = new JCheckBox("Reduzir espaço ocioso ao gerar dados GOD");
    private final JTextArea result = text("Nenhuma imagem analisada.", 0);

    ConversionPanel(DesktopApp app) {
        this.app = app;
        JPanel controls = form();
        field(controls, 0, "Imagem ISO", source, app.pick("Escolher ISO…", source, JFileChooser.FILES_ONLY));
        field(controls, 1, "Pasta de saída", destination,
                app.pick("Escolher pasta…", destination, JFileChooser.DIRECTORIES_ONLY));
        field(controls, 2, "", row(button("Analisar ISO", () -> app.guarded(this::analyze)),
                primary("Extrair para pasta XEX", () -> app.guarded(() -> convert(false))),
                button("Converter para GOD", () -> app.guarded(() -> convert(true)))), null);
        field(controls, 3, "", trim, null);
        field(controls, 4, "", row(button("Converter ISOs em lote…", () -> app.guarded(this::batch))), null);
        JPanel output = new JPanel(new BorderLayout(0, 8));
        output.setOpaque(false);
        JLabel label = new JLabel("Resultado da imagem");
        label.setFont(label.getFont().deriveFont(Font.BOLD, 14f));
        output.add(label, BorderLayout.NORTH);
        output.add(new JScrollPane(result));
        panel = section("Conversor de imagens",
                "Para XEX, use uma pasta vazia. GOD cria a estrutura de conteúdo na pasta escolhida.",
                controls, output);
    }

    private Path iso() throws IOException {
        Path file = path(source, "Escolha uma imagem ISO.").toRealPath();
        if (!Files.isRegularFile(file)) throw new IOException("Escolha um arquivo ISO regular.");
        return file;
    }

    private void analyze() throws IOException {
        Path file = iso();
        app.run("Análise da ISO", false, true, task -> {
            try (FileChannelSource image = FileChannelSource.open(file)) {
                return describe(XdvdfsExtractor.analyze(image));
            }
        }, result::setText);
    }

    private void convert(boolean god) throws IOException {
        Path file = iso();
        Path selected = path(destination, "Escolha uma pasta de saída.");
        Path parent = selected.getParent();
        if (parent == null) throw new IOException("Escolha uma subpasta para a saída.");
        Path output = parent.toRealPath().resolve(selected.getFileName());
        if (Files.exists(output, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isDirectory(output, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("A saída precisa ser uma pasta comum.");
            }
            if (!god) {
                try (var children = Files.newDirectoryStream(output)) {
                    if (children.iterator().hasNext()) throw new IOException("A pasta de saída precisa estar vazia.");
                }
            }
        }
        String title = god ? JOptionPane.showInputDialog(app.frame, "Nome do jogo no pacote GOD", file.getFileName()
                .toString().replaceFirst("(?i)\\.iso$", "")) : "";
        if (title == null) return;
        boolean reduce = trim.isSelected();
        app.run(god ? "Geração de dados GOD" : "Extração XEX", true, true, task -> {
            try (FileChannelSource image = FileChannelSource.open(file)) {
                ProgressListener progress = new ProgressListener() {
                    @Override public void onStage(Stage stage) { task.update(switch (stage) {
                        case ANALYZING -> "Analisando a imagem…";
                        case VERIFYING -> "Verificando a saída…";
                        default -> "Processando a imagem…";
                    }, 0, 0); }
                    @Override public void onProgress(long done, long total, String current) {
                        task.update(current == null || current.isBlank() ? "Processando…" : current, done, total);
                    }
                    @Override public boolean isCancelled() { return task.cancelled(); }
                };
                if (god) {
                    var pack = GodPackage.write(image, output, title, reduce, progress);
                    var outcome = pack.volume();
                    return describe(outcome.image()) + "\n\nPartes verificadas: " + outcome.result().partCount()
                            + "\nCabeçalho LIVE: " + pack.header() + "\nDados: " + pack.data()
                            + notes(outcome.warnings());
                }
                Path existing = Files.exists(output) ? output : output.getParent();
                var options = ExtractionOptions.defaults().withAvailableBytes(Files.getFileStore(existing).getUsableSpace());
                var extracted = XdvdfsExtractor.extract(image, new DirectorySink(output), options, progress);
                return describe(extracted.summary()) + "\n\nPasta: " + output + "\nVerificação SHA-256: concluída"
                        + notes(extracted.warnings());
            }
        }, result::setText);
    }

    private static String describe(ImageSummary summary) {
        return "Formato: " + summary.layout() + "\nArquivos: " + summary.fileCount()
                + "\nPastas: " + summary.directoryCount() + "\nBytes de arquivos: " + summary.totalBytes()
                + "\ndefault.xex: " + (summary.hasDefaultXex() ? "encontrado" : "ausente");
    }

    private void batch() throws IOException {
        Path output = TransferPanel.localDirectory(path(destination, "Escolha uma pasta de saída existente."));
        JFileChooser chooser = new JFileChooser();
        chooser.setMultiSelectionEnabled(true);
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Imagens ISO", "iso"));
        if (chooser.showOpenDialog(app.frame) != JFileChooser.APPROVE_OPTION) return;
        var inputs = java.util.Arrays.stream(chooser.getSelectedFiles()).map(java.io.File::toPath).distinct().toList();
        boolean reduce = trim.isSelected();
        app.run("Conversão GOD em lote", true, true, task -> {
            var report = new java.util.ArrayList<String>();
            for (int index = 0; index < inputs.size(); index++) {
                if (task.cancelled()) break;
                Path file = inputs.get(index);
                String label = (index + 1) + "/" + inputs.size() + " · " + file.getFileName();
                task.update(label, 0, 0);
                try (FileChannelSource image = FileChannelSource.open(file)) {
                    long required = GodPackage.requiredBytes(image);
                    if (required > Files.getFileStore(output).getUsableSpace()) {
                        throw new IOException("Espaço insuficiente para " + required + " bytes.");
                    }
                    var generated = GodPackage.write(image, output,
                            file.getFileName().toString().replaceFirst("(?i)\\.iso$", ""), reduce,
                            new ProgressListener() {
                                @Override public void onProgress(long done, long total, String current) {
                                    task.update(label, done, total);
                                }
                                @Override public boolean isCancelled() { return task.cancelled(); }
                            });
                    report.add(label + " · concluído · " + generated.header());
                } catch (IOException | RuntimeException e) {
                    report.add(label + " · " + (task.cancelled() ? "cancelado" : e.getMessage()));
                }
            }
            if (report.size() < inputs.size()) report.add((inputs.size() - report.size()) + " ISO(s) pendente(s).");
            return String.join("\n", report);
        }, result::setText);
    }

    private static String notes(java.util.List<String> warnings) {
        return warnings.isEmpty() ? "" : "\n\n" + String.join("\n", warnings);
    }
}
