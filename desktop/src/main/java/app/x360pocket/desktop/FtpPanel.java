package app.x360pocket.desktop;

import app.x360pocket.ftp.FtpConfig;
import app.x360pocket.transfer.EntryInfo;
import app.x360pocket.transfer.FtpEndpoint;
import app.x360pocket.transfer.FtpDiagnostic;
import app.x360pocket.transfer.JobSpec;
import app.x360pocket.transfer.LocalEndpoint;
import app.x360pocket.transfer.PathUtil;
import java.awt.BorderLayout;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;
import javax.swing.*;

import static app.x360pocket.desktop.DesktopApp.*;

final class FtpPanel {
    final JPanel panel;
    private final DesktopApp app;
    private final Preferences profiles;
    private final JComboBox<String> saved = new JComboBox<>();
    private final JTextField host = new JTextField(18);
    private final JTextField port = new JTextField("21", 4);
    private final JTextField user = new JTextField("xbox", 10);
    private final JPasswordField password = new JPasswordField(10);
    private final JTextField root = new JTextField("/", 12);
    private final JLabel location = new JLabel("Desconectado");
    private final JLabel warnings = new JLabel(" ");
    private final JCheckBox useTemp = new JCheckBox("Usar arquivo temporário nas transferências", true);
    private final DefaultListModel<EntryInfo> entries = new DefaultListModel<>();
    private final JList<EntryInfo> files = new JList<>(entries);
    private Connection active;
    private String directory = "";
    private boolean loadingProfiles;

    private record Connection(FtpConfig config, String root) {}
    private record Listing(List<EntryInfo> entries, List<String> warnings) {}

    FtpPanel(DesktopApp app) {
        this.app = app;
        profiles = app.settings.node("ftp");
        JPanel controls = form();
        field(controls, 0, "Perfil", saved, row(button("Salvar…", () -> app.guarded(this::save)),
                button("Remover", () -> app.guarded(this::remove))));
        field(controls, 1, "Servidor", row(new JLabel("Host"), host, new JLabel("Porta"), port,
                new JLabel("Raiz"), root), null);
        field(controls, 2, "Credenciais", row(new JLabel("Usuário"), user, new JLabel("Senha"), password,
                primary("Conectar", () -> app.guarded(this::connect)),
                button("Testar conexão", () -> app.guarded(this::testConnection))), null);
        field(controls, 3, "", useTemp, null);
        label(host, "Host");
        label(port, "Porta");
        label(user, "Usuário");
        label(password, "Senha");
        label(root, "Raiz FTP");
        for (JTextField input : List.of(host, port, user, password, root)) DesktopTheme.fieldStyle(input);
        password.addActionListener(event -> app.guarded(this::connect));
        saved.addActionListener(event -> {
            if (!loadingProfiles) loadProfile();
        });
        app.guarded(() -> reloadProfiles(null));

        files.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        files.setFixedCellHeight(34);
        files.setCellRenderer(new DefaultListCellRenderer() {
            @Override public java.awt.Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean selected, boolean focus) {
                putClientProperty("html.disable", true);
                EntryInfo entry = (EntryInfo) value;
                String size = entry.size() < 0 ? "" : "   ·   " + entry.size() + " bytes";
                super.getListCellRendererComponent(list,
                        entry.isDirectory() ? entry.name() + "/" : entry.name() + size, index, selected, focus);
                setIcon(entry.isDirectory() ? DesktopTheme.TabIcon.FOLDER : null);
                setIconTextGap(9);
                setBorder(new javax.swing.border.EmptyBorder(0, 11, 0, 11));
                return this;
            }
        });
        files.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent event) {
                if (event.getClickCount() == 2 && files.getSelectedValue() != null
                        && files.getSelectedValue().isDirectory()) app.guarded(FtpPanel.this::openFolder);
            }
        });
        JPanel browser = new JPanel(new BorderLayout(0, 6));
        browser.add(location, BorderLayout.NORTH);
        browser.add(new JScrollPane(files));
        JPanel footer = new JPanel(new BorderLayout());
        footer.add(warnings, BorderLayout.NORTH);
        footer.add(row(button("Abrir pasta", () -> app.guarded(this::openFolder)),
                button("Subir", () -> app.guarded(() -> browse(connection(), PathUtil.parent(directory)))),
                button("Atualizar", () -> app.guarded(() -> browse(connection(), directory))),
                button("Enviar…", () -> app.guarded(this::upload)),
                button("Baixar…", () -> app.guarded(this::download))), BorderLayout.SOUTH);
        browser.add(footer, BorderLayout.SOUTH);
        panel = section("Navegador FTP", "FTP simples para a rede local. Os perfis salvam endereço e usuário.",
                controls, browser);
    }

    private static void label(JComponent field, String name) {
        field.getAccessibleContext().setAccessibleName(name);
    }

    private void connect() { browse(formConnection(), ""); }

    private void testConnection() {
        Connection selected = formConnection();
        app.<String>run("Teste de FTP", false, false,
                task -> FtpDiagnostic.test(selected.config(), selected.root()),
                result -> JOptionPane.showMessageDialog(app.frame, text(result, 5), "Diagnóstico de FTP",
                        JOptionPane.INFORMATION_MESSAGE));
    }

    private Connection formConnection() {
        String server = host.getText().strip();
        if (server.isEmpty()) throw new IllegalArgumentException("Informe o IP ou hostname do console.");
        int number;
        try { number = Integer.parseInt(port.getText().strip()); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("Informe uma porta entre 1 e 65535."); }
        if (number < 1 || number > 65535) throw new IllegalArgumentException("Informe uma porta entre 1 e 65535.");
        char[] secret = password.getPassword();
        String pass;
        try { pass = new String(secret); }
        finally { Arrays.fill(secret, '\0'); }
        return new Connection(new FtpConfig(server, number, user.getText(), pass), root.getText().strip());
    }

    private Connection connection() {
        if (active == null) throw new IllegalArgumentException("Conecte ao servidor FTP primeiro.");
        return active;
    }

    private void browse(Connection connection, String relative) {
        app.<Listing>run("Listagem FTP", false, false, task -> {
            try (FtpEndpoint endpoint = endpoint(connection)) {
                List<EntryInfo> list = endpoint.list(relative).stream().sorted(
                        Comparator.comparing(EntryInfo::isDirectory).reversed()
                                .thenComparing(EntryInfo::name, String.CASE_INSENSITIVE_ORDER)).toList();
                return new Listing(list, endpoint.drainWarnings());
            }
        }, listing -> {
            active = connection;
            directory = relative;
            location.setText(connection.config.host + "   ·   " + PathUtil.join(
                    connection.root.isEmpty() ? "/" : connection.root, relative));
            entries.clear();
            entries.addAll(listing.entries);
            warnings.setText(listing.warnings.isEmpty() ? " " : listing.warnings.size() + " aviso(s) na listagem");
            warnings.setToolTipText(listing.warnings.isEmpty() ? null : listing.warnings.get(0));
        });
    }

    private void openFolder() throws IOException {
        EntryInfo entry = selection();
        if (!entry.isDirectory()) throw new IllegalArgumentException("Selecione uma pasta.");
        browse(connection(), PathUtil.join(directory, entry.name()));
    }

    private void upload() throws IOException {
        Connection connection = connection();
        Path choice = app.choose("Enviar arquivo ou pasta", JFileChooser.FILES_AND_DIRECTORIES);
        if (choice == null) return;
        Path source = TransferPanel.localSource(choice);
        String name = source.getFileName().toString();
        String remote = PathUtil.join(directory, name);
        app.previewAndEnqueue(new JobSpec("Envio FTP de " + name, new LocalEndpoint(source.getParent()), name,
                endpoint(connection), remote).useTempFile(useTemp.isSelected()));
    }

    private void download() throws IOException {
        Connection connection = connection();
        EntryInfo entry = selection();
        Path choice = app.choose("Salvar em pasta local", JFileChooser.DIRECTORIES_ONLY);
        if (choice == null) return;
        Path destination = TransferPanel.localDirectory(choice);
        app.previewAndEnqueue(new JobSpec("Download FTP de " + entry.name(), endpoint(connection),
                PathUtil.join(directory, entry.name()), new LocalEndpoint(destination), entry.name())
                .useTempFile(useTemp.isSelected()));
    }

    private EntryInfo selection() throws IOException {
        EntryInfo entry = files.getSelectedValue();
        if (entry == null) throw new IllegalArgumentException("Selecione um arquivo ou uma pasta.");
        PathUtil.validateName(entry.name());
        return entry;
    }

    private static FtpEndpoint endpoint(Connection connection) {
        return new FtpEndpoint(connection.config, connection.root);
    }

    private void save() throws BackingStoreException {
        String name = JOptionPane.showInputDialog(app.frame, "Nome do perfil", saved.getSelectedItem());
        if (name == null || name.isBlank()) return;
        name = name.strip();
        if (name.length() > 80) throw new IllegalArgumentException("Use um nome com até 80 caracteres.");
        if (host.getText().isBlank()) throw new IllegalArgumentException("Informe o endereço do FTP.");
        Preferences profile = profiles.node(key(name));
        profile.put("name", name);
        profile.put("host", host.getText().strip());
        profile.put("port", port.getText().strip());
        profile.put("user", user.getText());
        profile.put("root", root.getText().strip());
        profile.flush();
        reloadProfiles(name);
    }

    private void remove() throws BackingStoreException {
        String name = (String) saved.getSelectedItem();
        if (name == null || !app.confirm("Remover perfil", "Remover o perfil FTP “" + name + "”?")) return;
        profiles.node(key(name)).removeNode();
        profiles.flush();
        reloadProfiles(null);
    }

    private void reloadProfiles(String name) throws BackingStoreException {
        List<String> names = Arrays.stream(profiles.childrenNames()).map(profiles::node)
                .map(node -> node.get("name", "")).filter(value -> !value.isBlank())
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();
        loadingProfiles = true;
        saved.setModel(new DefaultComboBoxModel<>(names.toArray(String[]::new)));
        saved.setSelectedItem(name);
        loadingProfiles = false;
    }

    private void loadProfile() {
        String name = (String) saved.getSelectedItem();
        if (name == null) return;
        Preferences profile = profiles.node(key(name));
        host.setText(profile.get("host", ""));
        port.setText(profile.get("port", "21"));
        user.setText(profile.get("user", "xbox"));
        root.setText(profile.get("root", "/"));
        password.setText("");
        active = null;
        directory = "";
        entries.clear();
        warnings.setText(" ");
        location.setText("Desconectado");
    }

    private static String key(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
