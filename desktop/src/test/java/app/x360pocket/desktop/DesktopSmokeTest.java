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
            conversion(temp);
            storage(temp);
            content(temp);
            fatx(temp);
            ftp(temp);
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
            System.out.println("PASSOU  interface Linux: ISO/XEX, pacote GOD, importação/exportação, FATX, fila restaurada, FTP e histórico");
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
        field("Imagem ISO", iso.toString());
        click("Analisar ISO");
        await("analisar ISO", () -> textContains("default.xex: encontrado"));
        capture("conversor");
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
        await("copiar pasta local", () -> jobState(0, "Concluído"));
        capture("arquivos");
        check(Arrays.equals(DATA, Files.readAllBytes(out.resolve("origem/subpasta/arquivo"))), "Bytes da cópia local");
        click("Ver detalhes");
        await("verificar SHA-256", () -> textContains("HASH_MATCHED"));
        answer("Detalhes da transferência", JOptionPane.OK_OPTION);
    }

    private static void content(Path temp) throws Exception {
        Path root = Files.createDirectories(temp.resolve("Content/0000000000000000"));
        Path folder = Files.createDirectories(root.resolve("1234abcd/00000002"));
        Path file = Files.write(folder.resolve("dlc"), new StfsPackageBuilder().title(0x1234ABCD, "Jogo teste").build());
        tab("Conteúdo");
        field("Pasta de conteúdo", root.toString());
        click("Varrer");
        await("varrer pacote", () -> table().getRowCount() == 1);
        field("Nome ou Title ID", "inexistente");
        await("filtrar conteúdo", () -> table().getRowCount() == 0);
        field("Nome ou Title ID", "1234abcd");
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
        field("Nome ou Title ID", "98765432");
        click("Importar pacotes…");
        choose("Escolher pacotes STFS", header, true);
        answer("Importar 1 pacote(s)", JOptionPane.OK_OPTION);
        answer("Importação de conteúdo", JOptionPane.OK_OPTION);
        await("listar GOD importado", () -> table().getRowCount() == 1);
        GodContentSet.verify(root.resolve(relativeGod));
        edt(() -> table().setRowSelectionInterval(0, 0));
        click("Exportar seleção…");
        choose("Pasta para exportação", export, false);
        answer("Exportação de conteúdo", JOptionPane.OK_OPTION);
        Path exportedGod = export.resolve(relativeGod);
        GodContentSet.verify(exportedGod);
        check(Files.mismatch(header, exportedGod) == -1, "Cabeçalho GOD preservado");
        check(Files.mismatch(header.resolveSibling("55667788.data/Data0000"),
                exportedGod.resolveSibling("55667788.data/Data0000")) == -1, "Dados GOD preservados");
    }

    private static void fatx(Path temp) throws Exception {
        int start = 0x2000;
        byte[] disk = new byte[0x4000];
        var volume = ByteBuffer.wrap(disk).putInt(0, 0x58544146).putInt(8, 1).putInt(12, 1);
        volume.putShort(0x1002, (short) -1).putShort(0x1004, (short) -1)
                .putShort(0x1006, (short) 4).putShort(0x1008, (short) -1);
        Arrays.fill(disk, start, start + 1024, (byte) -1);
        writeFatxEntry(volume, start, "Content", 0x10, 2, 0);
        writeFatxEntry(volume, start + 512, "jogo", 0, 3, 515);
        byte[] payload = new byte[515];
        Arrays.fill(payload, (byte) 42);
        System.arraycopy(payload, 0, disk, start + 1024, payload.length);
        Path image = Files.write(temp.resolve("particao.fatx"), disk);
        Path destination = Files.createDirectory(temp.resolve("fatx-export"));
        tab("FATX");
        field("Dispositivo ou imagem", image.toString());
        click("Detectar FATX");
        await("detectar partição FATX", () -> find(tabs.getSelectedComponent(),
                JComboBox.class, box -> box.getItemCount() == 1) != null);
        click("Abrir volume");
        await("ler raiz FATX", () -> list().getModel().getSize() == 1);
        edt(() -> list().setSelectedIndex(0));
        click("Abrir pasta");
        await("navegar em FATX", () -> list().getModel().getElementAt(0).toString().startsWith("jogo"));
        edt(() -> list().setSelectedIndex(0));
        click("Exportar seleção…");
        choose("Exportar para pasta local", destination, false);
        answer("Exportação FATX", JOptionPane.OK_OPTION);
        check(Arrays.equals(payload, Files.readAllBytes(destination.resolve("jogo"))), "Exportação FATX entre clusters");
        check(Arrays.equals(disk, Files.readAllBytes(image)), "Imagem FATX preservada");
    }

    private static void writeFatxEntry(ByteBuffer disk, int offset, String name, int attributes, int cluster, int size) {
        byte[] bytes = name.getBytes(StandardCharsets.US_ASCII);
        disk.put(offset, (byte) bytes.length).put(offset + 1, (byte) attributes);
        System.arraycopy(bytes, 0, disk.array(), offset + 2, bytes.length);
        disk.putInt(offset + 0x2C, cluster).putInt(offset + 0x30, size);
    }

    private static void recoverQueue(Path temp) throws Exception {
        Path source = Files.write(temp.resolve("retomar.bin"), DATA);
        Path target = Files.createDirectory(temp.resolve("restaurado"));
        Path conflict = Files.write(target.resolve(source.getFileName()), new byte[]{1});
        tab("Arquivos e fila");
        field("Origem local", source.toString());
        field("Pasta de destino", target.toString());
        click("Copiar");
        await("reter transferência com conflito", () -> jobState(3, "Concluído com falhas"));
        close();
        Files.move(conflict, target.resolve("conflito-preservado"));
        Files.write(target.resolve("retomar.bin.x360part"), Arrays.copyOf(DATA, 2));
        launch();
        tab("Arquivos e fila");
        await("restaurar fila", () -> jobState(0, "Pausado"));
        edt(() -> table().setRowSelectionInterval(0, 0));
        click("Retomar");
        await("retomar cópia após reabertura", () -> jobState(0, "Concluído"));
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
            click("Conectar");
            await("listar diretórios FTP", () -> list().getModel().getSize() == 1);
            edt(() -> list().setSelectedIndex(0));
            click("Abrir pasta");
            await("abrir pasta FTP", () -> list().getModel().getSize() == 0);
            Path source = Files.write(temp.resolve("ftp.bin"), DATA);
            click("Enviar…");
            choose("Enviar arquivo ou pasta", source, false);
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
