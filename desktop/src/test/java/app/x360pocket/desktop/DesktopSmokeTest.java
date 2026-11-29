package app.x360pocket.desktop;

import app.x360pocket.content.GodContentSet;
import app.x360pocket.content.StfsPackageBuilder;
import app.x360pocket.conversion.xdvdfs.XdvdfsImageBuilder;
import app.x360pocket.ftp.FakeFtpServer;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.MouseEvent;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.function.Predicate;
import javax.imageio.ImageIO;
import javax.swing.*;

public final class DesktopSmokeTest {
    private static final byte[] DATA = {1, 3, 5, 7, 9};
    private static JFrame frame;
    private static JTabbedPane tabs;
    private static Path previews;

    public static void main(String[] args) {
        try {
            Path temp = Path.of(args[0]);
            if (args.length > 1 && !args[1].isBlank()) previews = Files.createDirectories(Path.of(args[1]));
            launch();
            check(edt(() -> !frame.getIconImages().isEmpty()), "Logo da janela carregada");
            check(edt(() -> java.util.stream.IntStream.range(0, tabs.getTabCount())
                    .mapToObj(tabs::getTitleAt).toList())
                    .equals(java.util.List.of("Conversor", "FTP", "Conteúdo", "Arquivos e fila", "Histórico", "Ferramentas")),
                    "Abas disponíveis no desktop");
            conversion(temp);
            storage(temp);
            content(temp);
            achievements(temp);
            ftp(temp);
            tools(temp);
            recoverQueue(temp);
            tab("Histórico");
            check(edt(() -> find(tabs.getSelectedComponent(), JList.class, list -> list.getModel().getSize() >= 5)) != null,
                    "Histórico persistido");
            tab("FTP");
            edt(() -> {
                JComboBox<?> profiles = find(tabs.getSelectedComponent(), JComboBox.class, item -> true);
                check(profiles.getItemCount() == 1 && profiles.getItemAt(0).equals("Console de teste"), "Perfil FTP persistido");
                profiles.setSelectedIndex(0);
                JPasswordField password = find(tabs.getSelectedComponent(), JPasswordField.class, item -> true);
                check(password.getPassword().length == 0, "A senha não deve ser persistida");
            });
            close();
            check(MountedDrives.parse(java.util.List.of(
                    "36 25 8:16 / /media/neko/Meu\\040HD ro,nosuid - vfat /dev/sdb rw")).get(0)
                    .toString().equals("Meu HD · somente leitura"), "Nome e estado do HD montado");
            System.out.println("PASSOU  interface Linux: biblioteca, conversão, fila, FTP, ferramentas e histórico");
            System.exit(0);
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
    }

    private static void launch() throws Exception {
        DesktopApp.main(new String[0]);
        await("abrir janela", () -> {
            for (Window window : Window.getWindows()) {
                if (window instanceof JFrame found && found.isShowing() && found.getTitle().equals("Set360x")) {
                    frame = found;
                    tabs = find(frame, JTabbedPane.class, component -> true);
                    return tabs != null;
                }
            }
            return false;
        });
    }

    private static void close() throws Exception {
        edt(() -> frame.dispatchEvent(new WindowEvent(frame, WindowEvent.WINDOW_CLOSING)));
        await("fechar janela", () -> !frame.isShowing());
    }

    private static void conversion(Path temp) throws Exception {
        byte[] xex = ByteBuffer.allocate(56).putInt(0, 0x58455832).putInt(20, 1)
                .putInt(24, 0x40006).putInt(28, 32).putInt(32, 0x55667788)
                .putInt(44, 0x98765432).put(48, (byte) 2).put(50, (byte) 1).put(51, (byte) 1).array();
        Path iso = Files.write(temp.resolve("teste.iso"), XdvdfsImageBuilder.singleFile("default.xex", xex));
        tab("Conversor");
        capture("conversor");
        field("Imagem ISO", iso.toString());
        click("Analisar ISO");
        await("analisar ISO", () -> textContains("default.xex: encontrado"));
        Path extracted = temp.resolve("extraído");
        field("Pasta de saída", extracted.toString());
        click("Extrair para pasta XEX");
        await("extrair XEX", () -> textContains("SHA-256: concluída"));
        check(Arrays.equals(xex, Files.readAllBytes(extracted.resolve("default.xex"))), "Bytes do XEX");
        Path god = temp.resolve("god");
        field("Pasta de saída", god.toString());
        click("Converter para GOD");
        fillPrompt("Jogo GOD de teste");
        await("gerar GOD completo", () -> textContains("Cabeçalho LIVE"));
        Path header = god.resolve("98765432/00007000/55667788");
        GodContentSet.verify(header);
        try (var image = app.x360pocket.conversion.xdvdfs.FileChannelSource.open(iso)) {
            long estimated = app.x360pocket.conversion.god.GodPackage.requiredBytes(image);
            check(estimated == Files.size(header) + Files.size(header.resolveSibling("55667788.data/Data0000")),
                    "Estimativa da conversão GOD");
        }
        check(Files.size(header.resolveSibling("55667788.data").resolve("Data0000")) > 0, "Parte de dados GOD");
    }

    private static void storage(Path temp) throws Exception {
        Path source = Files.createDirectories(temp.resolve("origem/subpasta"));
        Files.write(source.resolve("arquivo"), DATA);
        Path out = Files.createDirectory(temp.resolve("copia"));
        tab("Arquivos e fila");
        field("Origem local", source.getParent().toString());
        field("Pasta de destino", out.toString());
        click("Copiar");
        answer("Revisar transferência", JOptionPane.OK_OPTION);
        await("copiar pasta local", () -> jobState(0, "Concluído"));
        capture("arquivos");
        check(Arrays.equals(DATA, Files.readAllBytes(out.resolve("origem/subpasta/arquivo"))), "Bytes da cópia local");
        click("Ver detalhes");
        await("verificar SHA-256", () -> textContains("HASH_MATCHED"));
        answer("Detalhes da transferência", JOptionPane.OK_OPTION);
    }

    private static void tools(Path temp) throws Exception {
        Path source = Files.createDirectory(temp.resolve("auditoria-origem"));
        Path target = Files.createDirectory(temp.resolve("auditoria-destino"));
        Files.write(source.resolve("jogo"), new byte[]{1, 2});
        Files.write(source.resolve("duplicado"), new byte[]{1, 2});
        Files.write(target.resolve("jogo"), new byte[]{1, 3});
        tab("Ferramentas");
        field("Biblioteca ou arquivo", source.toString());
        field("Pasta de destino", target.toString());
        click("Conferir pastas por SHA-256");
        await("achar arquivo diferente de mesmo tamanho", () -> textContains("Diferente · jogo"));
        click("Encontrar duplicados");
        await("achar cópia idêntica", () -> textContains("Idêntico por SHA-256 · jogo ↔ duplicado"));
    }

    private static void content(Path temp) throws Exception {
        Path root = Files.createDirectories(temp.resolve("Content/0000000000000000"));
        Path folder = Files.createDirectories(root.resolve("1234abcd/00000002"));
        Path file = Files.write(folder.resolve("dlc"), new StfsPackageBuilder().title(0x1234ABCD, "Jogo teste").build());
        tab("Conteúdo");
        listMode("Lista");
        field("Pasta de conteúdo", root.toString());
        click("Carregar jogos");
        await("varrer pacote", () -> table().getRowCount() == 1);
        field("Buscar jogo", "inexistente");
        await("filtrar conteúdo", () -> table().getRowCount() == 0);
        field("Buscar jogo", "1234abcd");
        await("buscar Title ID", () -> table().getRowCount() == 1);
        check(edt(() -> table().getValueAt(0, 2)).equals("DLCs"), "Categoria do pacote");
        capture("conteudo");

        edt(() -> table().setRowSelectionInterval(0, 0));
        click("Editar nome");
        fillPrompt("Nome local");
        await("atualizar nome do título", () -> table().getValueAt(0, 0).equals("Nome local"));
        edt(() -> table().setRowSelectionInterval(0, 0));
        Path export = Files.createDirectory(temp.resolve("exportado"));
        click("Exportar seleção…");
        choose("Pasta para exportação", export, false);
        answer("Revisar exportação", JOptionPane.OK_OPTION);
        answer("Exportação de conteúdo", JOptionPane.OK_OPTION);
        check(Files.mismatch(file, export.resolve("1234ABCD/00000002/dlc")) == -1, "Pacote exportado");

        Path newPackage = Files.write(temp.resolve("dlc-novo"), Files.readAllBytes(file));
        click("Importar pacotes…");
        choose("Escolher pacotes STFS", newPackage, true);
        answer("Importar 1 pacote(s)", JOptionPane.OK_OPTION);
        answer("Importação de conteúdo", JOptionPane.OK_OPTION);
        await("atualizar biblioteca após importação", () -> table().getRowCount() == 2);
        check(Files.mismatch(newPackage, folder.resolve("dlc-novo")) == -1, "Pacote importado");

        Path relativeGod = Path.of("98765432/00007000/55667788");
        Path header = temp.resolve("god").resolve(relativeGod);
        field("Buscar jogo", "98765432");
        click("Importar pacotes…");
        choose("Escolher pacotes STFS", header, true);
        answer("Importar 1 pacote(s)", JOptionPane.OK_OPTION);
        answer("Importação de conteúdo", JOptionPane.OK_OPTION);
        await("listar GOD importado", () -> table().getRowCount() == 1);
        GodContentSet.verify(root.resolve(relativeGod));
        edt(() -> table().setRowSelectionInterval(0, 0));
        click("Exportar seleção…");
        choose("Pasta para exportação", export, false);
        answer("Revisar exportação", JOptionPane.OK_OPTION);
        answer("Exportação de conteúdo", JOptionPane.OK_OPTION);
        Path exportedGod = export.resolve(relativeGod);
        GodContentSet.verify(exportedGod);
        check(Files.mismatch(header, exportedGod) == -1, "Cabeçalho GOD preservado");
        check(Files.mismatch(header.resolveSibling("55667788.data/Data0000"),
                exportedGod.resolveSibling("55667788.data/Data0000")) == -1, "Dados GOD preservados");

        field("Buscar jogo", "");
        await("mostrar vários títulos", () -> table().getRowCount() == 3);
        edt(() -> table().setRowSelectionInterval(0, 2));
        Path batch = Files.createDirectory(temp.resolve("exportado-em-lote"));
        click("Exportar seleção…");
        choose("Pasta para exportação", batch, false);
        answer("Revisar exportação", JOptionPane.OK_OPTION);
        answer("Exportação de conteúdo", JOptionPane.OK_OPTION);
        check(Files.mismatch(file, batch.resolve("1234ABCD/00000002/dlc")) == -1, "DLC no lote");
        check(Files.mismatch(newPackage, batch.resolve("1234ABCD/00000002/dlc-novo")) == -1, "Segundo DLC no lote");
        GodContentSet.verify(batch.resolve(relativeGod));
        field("Buscar jogo", "98765432");
        await("voltar ao título GOD", () -> table().getRowCount() == 1);
    }

    private static void achievements(Path temp) throws Exception {
        listMode("Ícones");
        var browser = edt(() -> find(tabs.getSelectedComponent(), JList.class, JList::isShowing));
        check(browser != null && edt(() -> browser.getModel().getSize()) == 1, "Jogo na galeria");
        edt(() -> browser.setSelectedIndex(0));
        var image = new BufferedImage(30, 30, BufferedImage.TYPE_INT_ARGB);
        var brush = image.createGraphics();
        brush.setColor(java.awt.Color.GREEN);
        brush.fillRect(0, 0, 30, 30);
        brush.dispose();
        var png = new ByteArrayOutputStream();
        ImageIO.write(image, "png", png);
        Path cover = Files.write(temp.resolve("capa.png"), png.toByteArray());
        click("Escolher capa…");
        choose("Escolher capa (PNG ou JPEG)", cover, false);
        await("carregar capa", () -> iconRenderer(browser, 0));
        capture("galeria");

        byte[] strings = spaStrings("Primeira conquista", "Complete o desafio.");
        var achievement = ByteBuffer.allocate(50).putInt(0, 0x58414348).putInt(4, 1)
                .putShort(12, (short) 1).putShort(14, (short) 7).putShort(16, (short) 1)
                .putShort(18, (short) 2).putInt(22, 5).putShort(26, (short) 25).array();
        var builder = ByteBuffer.allocate(24 + 3 * 18 + achievement.length + strings.length + png.size());
        builder.putInt(0x58444246).putInt(0x10000).putInt(3).putInt(3).putInt(0).putInt(0);
        builder.putShort((short) 1).putLong(0x58414348).putInt(0).putInt(achievement.length);
        builder.putShort((short) 3).putLong(9).putInt(achievement.length).putInt(strings.length);
        builder.putShort((short) 2).putLong(5).putInt(achievement.length + strings.length).putInt(png.size());
        builder.put(achievement).put(strings).put(png.toByteArray());
        Path spa = Files.write(temp.resolve("conquistas.spa"), builder.array());
        click("Ver conquistas");
        click("Abrir conquistas…");
        choose("Abrir arquivo de conquistas (.spa ou .gpd)", spa, false);
        await("listar conquista e ícone", () -> {
            var list = find(tabs.getSelectedComponent(), JList.class, JList::isShowing);
            var summary = find(tabs.getSelectedComponent(), JLabel.class, label -> label.getText().startsWith("1 conquista · 25 G"));
            return summary != null && list.getModel().getSize() == 1 && iconRenderer(list, 0);
        });
        var words = "Bloqueada\0Descrição pronta\0Ainda não completada\0".getBytes(StandardCharsets.UTF_16BE);
        var gpd = ByteBuffer.allocate(24 + 18 + 28 + words.length);
        gpd.putInt(0x58444246).putInt(0x10000).putInt(1).putInt(1).putInt(0).putInt(0);
        gpd.putShort((short) 1).putLong(7).putInt(0).putInt(28 + words.length);
        gpd.putInt(28).putInt(7).putInt(5).putInt(25).putInt(0).putLong(0).put(words);
        var profile = XboxGameData.read(Files.write(temp.resolve("98765432.gpd"), gpd.array()), "98765432");
        check(!profile.catalog() && !profile.achievements().get(0).unlocked()
                && profile.achievements().get(0).description().equals("Ainda não completada"), "Perfil GPD e estado da conquista");
        capture("conquistas");
    }

    private static byte[] spaStrings(String... values) {
        int size = 14;
        var data = new java.util.ArrayList<byte[]>();
        for (String value : values) {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            size += 4 + bytes.length;
            data.add(bytes);
        }
        var buffer = ByteBuffer.allocate(size).putInt(0x58535452).putInt(1).putInt(size).putShort((short) values.length);
        int id = 1;
        for (byte[] bytes : data) buffer.putShort((short) id++).putShort((short) bytes.length).put(bytes);
        return buffer.array();
    }

    private static <T> boolean iconRenderer(JList<T> list, int index) {
        var cell = list.getCellRenderer().getListCellRendererComponent(list, list.getModel().getElementAt(index),
                index, false, false);
        return find(cell, JLabel.class, label -> label.getIcon() != null) != null;
    }

    private static void listMode(String mode) throws Exception {
        edt(() -> {
            var choice = find(tabs.getSelectedComponent(), JComboBox.class,
                    box -> "Visualização da biblioteca".equals(box.getAccessibleContext().getAccessibleName()));
            choice.setSelectedItem(mode);
        });
    }

    private static void recoverQueue(Path temp) throws Exception {
        Path source = Files.write(temp.resolve("retomar.bin"), DATA);
        Path target = Files.createDirectory(temp.resolve("restaurado"));
        Path conflict = Files.write(target.resolve(source.getFileName()), new byte[]{1});
        tab("Arquivos e fila");
        field("Origem local", source.toString());
        field("Pasta de destino", target.toString());
        click("Copiar");
        answer("Revisar transferência", JOptionPane.OK_OPTION);
        await("reter transferência com conflito", () -> jobState(3, "Concluído com falhas"));
        close();
        Files.move(conflict, target.resolve("conflito-preservado"));
        Files.write(target.resolve("retomar.bin.x360part"), Arrays.copyOf(DATA, 2));
        launch();
        tab("Arquivos e fila");
        await("restaurar histórico e falhas da fila", () -> jobState(3, "Concluído com falhas"));
        edt(() -> table().setRowSelectionInterval(3, 3));
        click("Repetir falhas");
        await("repetir arquivo com falha após reabertura", () -> jobState(3, "Concluído"));
        check(Files.mismatch(source, conflict) == -1, "Bytes após retomada persistida");
    }

    private static void ftp(Path temp) throws Exception {
        try (FakeFtpServer server = new FakeFtpServer()) {
            server.addDirectory("/Hdd1");
            tab("FTP");
            field("Host", "127.0.0.1");
            field("Porta", Integer.toString(server.port()));
            field("Senha", "xbox");
            click("Salvar…");
            fillPrompt("Console de teste");
            click("Testar conexão");
            await("diagnosticar FTP", () -> textContains("Conexão e leitura verificadas"));
            answer("Diagnóstico de FTP", JOptionPane.OK_OPTION);
            click("Conectar");
            await("listar diretórios FTP", () -> list().getModel().getSize() == 1);
            edt(() -> list().setSelectedIndex(0));
            click("Abrir pasta");
            await("abrir pasta FTP", () -> list().getModel().getSize() == 0);
            Path source = Files.write(temp.resolve("ftp.bin"), DATA);
            click("Enviar…");
            choose("Enviar arquivo ou pasta", source, false);
            answer("Revisar transferência", JOptionPane.OK_OPTION);
            await("enviar FTP", () -> jobState(1, "Concluído"));
            check(Arrays.equals(DATA, server.fileBytes("/Hdd1/ftp.bin")), "Bytes enviados ao FTP");

            tab("FTP");
            click("Atualizar");
            await("listar arquivo enviado", () -> list().getModel().getSize() == 1);
            capture("ftp");
            edt(() -> list().setSelectedIndex(0));
            Path destination = Files.createDirectory(temp.resolve("download"));
            click("Baixar…");
            choose("Salvar em pasta local", destination, false);
            answer("Revisar transferência", JOptionPane.OK_OPTION);
            await("baixar FTP", () -> jobState(2, "Concluído"));
            check(Files.mismatch(source, destination.resolve("ftp.bin")) == -1, "Bytes baixados via FTP");
        }
    }

    private static boolean jobState(int row, String state) {
        JTable queue = table();
        return queue != null && queue.getRowCount() > row && queue.getValueAt(row, 2).equals(state);
    }

    private static void capture(String name) throws Exception {
        if (previews == null) return;
        BufferedImage screenshot = edt(() -> {
            Container surface = frame.getContentPane();
            BufferedImage output = new BufferedImage(surface.getWidth(), surface.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D painter = output.createGraphics();
            surface.printAll(painter);
            painter.dispose();
            return output;
        });
        ImageIO.write(screenshot, "png", previews.resolve(name + ".png").toFile());
    }

    private static JTable table() { return find(tabs.getSelectedComponent(), JTable.class, item -> true); }
    private static JList<?> list() { return find(tabs.getSelectedComponent(), JList.class, item -> true); }

    private static void tab(String title) throws Exception {
        edt(() -> {
            int index = tabs.indexOfTab(title);
            Rectangle target = tabs.getBoundsAt(index);
            int x = target.x + target.width / 2;
            int y = target.y + target.height / 2;
            tabs.dispatchEvent(new MouseEvent(tabs, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(),
                    MouseEvent.BUTTON1_DOWN_MASK, x, y, 1, false, MouseEvent.BUTTON1));
            tabs.dispatchEvent(new MouseEvent(tabs, MouseEvent.MOUSE_RELEASED, System.currentTimeMillis(),
                    0, x, y, 1, false, MouseEvent.BUTTON1));
            check(tabs.getSelectedIndex() == index, "Navegação para " + title);
        });
    }

    private static void field(String name, String value) throws Exception {
        edt(() -> {
            Component panel = tabs.getSelectedComponent();
            JLabel label = find(panel, JLabel.class, item -> item.getText().equals(name) && item.getLabelFor() != null);
            JTextField field = label != null ? (JTextField) label.getLabelFor() : find(panel, JTextField.class,
                    item -> name.equals(item.getAccessibleContext().getAccessibleName()));
            check(field != null, "Campo " + name);
            field.setText(value);
        });
    }

    private static void click(String name) throws Exception {
        JButton button = edt(() -> find(tabs.getSelectedComponent(), JButton.class, item -> name.equals(item.getText())));
        check(button != null && button.isEnabled(), "Botão " + name);
        SwingUtilities.invokeLater(() -> button.doClick(0));
    }

    private static boolean textContains(String text) {
        for (Window window : Window.getWindows()) {
            if (window.isShowing() && find(window, JTextArea.class, area -> area.getText().contains(text)) != null) return true;
        }
        return false;
    }

    private static void answer(String title, int response) throws Exception {
        await("diálogo " + title, () -> dialog(title) != null);
        edt(() -> find(dialog(title), JOptionPane.class, pane -> true).setValue(response));
    }

    private static void fillPrompt(String value) throws Exception {
        await("entrada de texto", () -> prompt() != null);
        edt(() -> {
            JOptionPane pane = prompt();
            pane.setInputValue(value);
            pane.setValue(JOptionPane.OK_OPTION);
        });
    }

    private static JOptionPane prompt() {
        for (Window window : Window.getWindows()) {
            if (window instanceof JDialog && window.isShowing()) {
                JOptionPane pane = find(window, JOptionPane.class, JOptionPane::getWantsInput);
                if (pane != null) return pane;
            }
        }
        return null;
    }

    private static void choose(String title, Path path, boolean multiple) throws Exception {
        await("seletor " + title, () -> dialog(title) != null);
        JFileChooser picker = edt(() -> find(dialog(title), JFileChooser.class, item -> true));
        edt(() -> picker.setCurrentDirectory(path.getParent().toFile()));
        edt(() -> {
            if (multiple) picker.setSelectedFiles(new java.io.File[]{path.toFile()});
            else picker.setSelectedFile(path.toFile());
            picker.approveSelection();
        });
    }

    private static JDialog dialog(String title) {
        for (Window window : Window.getWindows()) {
            if (window instanceof JDialog dialog && dialog.isShowing() && title.equals(dialog.getTitle())) return dialog;
        }
        return null;
    }

    private static <T extends Component> T find(Component parent, Class<T> type, Predicate<T> accepts) {
        if (type.isInstance(parent) && accepts.test(type.cast(parent))) return type.cast(parent);
        if (parent instanceof Container container) {
            for (Component component : container.getComponents()) {
                T match = find(component, type, accepts);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static void await(String step, Callable<Boolean> ready) throws Exception {
        long deadline = System.nanoTime() + 15_000_000_000L;
        do {
            if (edt(ready)) return;
            Thread.sleep(50);
        } while (System.nanoTime() < deadline);
        String context = edt(() -> Arrays.stream(Window.getWindows()).filter(Window::isShowing)
                .filter(JDialog.class::isInstance).map(JDialog.class::cast).map(dialog -> {
                    JTextArea area = find(dialog, JTextArea.class, item -> true);
                    return dialog.getTitle() + (area == null ? "" : " · " + area.getText());
                }).toList().toString());
        throw new AssertionError("Tempo esgotado: " + step + " · Diálogos abertos: " + context);
    }

    private static void edt(Runnable action) throws Exception { edt(() -> { action.run(); return null; }); }

    private static <T> T edt(Callable<T> action) throws Exception {
        FutureTask<T> result = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(result);
        return result.get();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
