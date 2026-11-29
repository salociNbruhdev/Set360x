package app.x360pocket.desktop;

import app.x360pocket.transfer.JobSpec;
import app.x360pocket.transfer.TransferPreview;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.prefs.Preferences;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableCellRenderer;

public final class DesktopApp {
    static final String VERSION = "0.6.0";
    final JFrame frame = new JFrame("Set360x");
    final Preferences settings = Preferences.userRoot().node("app/x360pocket/desktop");
    final TransferPanel transfer = new TransferPanel(this);
    private final JTabbedPane tabs = DesktopTheme.navigation();
    private final JProgressBar progress = new JProgressBar(0, 100);
    private final JLabel status = new JLabel("Pronto");
    private final JButton cancel = button("Cancelar operação", () -> {
        if (this.job != null) this.job.cancel.set(true);
    });
    private final DefaultListModel<String> history = new DefaultListModel<>();
    private final Timer timer;
    private Task<?> job;

    static void mainWindow() {
        DesktopTheme.install();
        new DesktopApp().frame.setVisible(true);
    }

    public static void main(String[] args) {
        if (args.length == 1 && args[0].equals("--version")) {
            System.out.println("Set360x " + VERSION);
            return;
        }
        if (System.getProperty("awt.useSystemAAFontSettings") == null) {
            System.setProperty("awt.useSystemAAFontSettings", "on");
        }
        SwingUtilities.invokeLater(DesktopApp::mainWindow);
    }

    DesktopApp() {
        for (int i = 0; i < 50; i++) {
            String entry = settings.get("history." + i, "");
            if (!entry.isEmpty()) history.addElement(entry);
        }
        tabs.addTab("Conversor", DesktopTheme.TabIcon.DISC, new ConversionPanel(this).panel);
        tabs.addTab("FTP", DesktopTheme.TabIcon.NETWORK, new FtpPanel(this).panel);
        tabs.addTab("Conteúdo", DesktopTheme.TabIcon.STACK, new ContentPanel(this).panel);
        tabs.addTab("Arquivos e fila", DesktopTheme.TabIcon.FOLDER, transfer.panel);
        tabs.addTab("Histórico", DesktopTheme.TabIcon.CLOCK, historyPanel());
        tabs.addTab("Ferramentas", DesktopTheme.TabIcon.FOLDER, new ToolsPanel(this).panel);
        for (int i = 0; i < tabs.getTabCount(); i++) tabs.setMnemonicAt(i, java.awt.event.KeyEvent.VK_1 + i);
        JMenuBar menuBar = new JMenuBar();
        JMenu accessibility = new JMenu("Acessibilidade");
        accessibility.setMnemonic(java.awt.event.KeyEvent.VK_A);
        JMenuItem appearance = new JMenuItem("Tamanho do texto e contraste…");
        appearance.addActionListener(event -> configureAppearance());
        accessibility.add(appearance);
        menuBar.add(accessibility);
        frame.setJMenuBar(menuBar);

        JPanel footer = DesktopTheme.card(new BorderLayout(10, 0), DesktopTheme.PANEL, 12);
        footer.setBorder(new EmptyBorder(5, 13, 5, 7));
        status.setIcon(DesktopTheme.dot());
        status.setIconTextGap(9);
        status.setForeground(DesktopTheme.MUTED);
        JLabel version = new JLabel("v" + VERSION);
        version.setForeground(DesktopTheme.MUTED);
        footer.add(status);
        footer.add(row(progress, cancel, version), BorderLayout.EAST);
        progress.setPreferredSize(new Dimension(110, 8));
        progress.setVisible(false);
        cancel.setEnabled(false);
        JPanel body = new JPanel(new BorderLayout(0, 13)) {
            private static final long serialVersionUID = 1L;
            @Override protected void paintChildren(Graphics graphics) {
                Graphics2D brush = (Graphics2D) graphics.create();
                brush.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                super.paintChildren(brush);
                brush.dispose();
            }
        };
        body.setBackground(DesktopTheme.CANVAS);
        body.setBorder(new EmptyBorder(15, 16, 15, 16));
        body.add(DesktopTheme.masthead(frame), BorderLayout.NORTH);
        body.add(tabs);
        body.add(footer, BorderLayout.SOUTH);
        frame.setContentPane(body);
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) {
                if (job != null || transfer.hasPending()) {
                    error("Pause as transferências e conclua ou cancele a operação atual antes de fechar.");
                    return;
                }
                guarded(() -> {
                    transfer.reconcile();
                    timer.stop();
                    transfer.queue.close();
                    frame.dispose();
                });
            }
        });
        frame.setMinimumSize(new Dimension(990, 620));
        frame.setSize(1140, 720);
        frame.setLocationByPlatform(true);
        timer = new Timer(250, event -> {
            if (job != null) {
                Progress update = job.update.get();
                status.setText(job.cancel.get() ? "Cancelando…" : update.message());
                progress.setIndeterminate(update.total() <= 0);
                if (update.total() > 0) progress.setValue(percent(update.done(), update.total()));
            }
            transfer.refresh(tabs.getSelectedComponent() == transfer.panel);
        });
        timer.start();
        SwingUtilities.invokeLater(transfer::restore);
    }

    private JPanel historyPanel() {
        JList<String> entries = new JList<>(history);
        entries.setFixedCellHeight(34);
        entries.setCellRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value,
                    int index, boolean selected, boolean focus) {
                putClientProperty("html.disable", true);
                super.getListCellRendererComponent(list, value, index, selected, focus);
                setBorder(new EmptyBorder(0, 11, 0, 11));
                return this;
            }
        });
        return section("Histórico", "Conversões, operações de conteúdo e resultados da fila neste computador.",
                row(button("Abrir histórico de transferências", () -> {
                    tabs.setSelectedComponent(transfer.panel);
                    transfer.refresh(true);
                })), new JScrollPane(entries));
    }

    private void configureAppearance() {
        var font = new JSpinner(new SpinnerNumberModel(Math.max(13, Math.min(18, settings.getInt("text-size", 13))), 13, 18, 1));
        var contrast = new JCheckBox("Contraste reforçado", settings.getBoolean("higher-contrast", false));
        if (JOptionPane.showConfirmDialog(frame, row(new JLabel("Tamanho do texto"), font, contrast),
                "Acessibilidade", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        settings.putInt("text-size", (Integer) font.getValue());
        settings.putBoolean("higher-contrast", contrast.isSelected());
        JOptionPane.showMessageDialog(frame, "A aparência será atualizada ao reabrir o Set360x.");
    }

    void record(String label, String result) {
        String at = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"));
        String entry = at + "  ·  " + label + "  ·  " + result;
        entry = entry.replaceAll("\\p{Cntrl}", " ");
        history.add(0, entry.length() > 720 ? entry.substring(0, 720) : entry);
        if (history.size() > 50) history.remove(50);
        for (int i = 0; i < history.size(); i++) settings.put("history." + i, history.get(i));
    }

    void previewAndEnqueue(JobSpec spec) {
        this.<TransferPreview>run("Prévia da transferência", true, false,
                task -> TransferPreview.inspect(spec, task::cancelled), preview -> {
            String message = "Origem · " + preview.source() + "\nDestino · " + preview.destination()
                    + "\n" + preview.files() + " arquivo(s) · " + preview.bytes() + " bytes"
                    + (preview.unknownSizes() == 0 ? "" : " · " + preview.unknownSizes() + " de tamanho desconhecido")
                    + "\nEspaço livre · " + (preview.freeBytes() < 0 ? "não informado" : preview.freeBytes() + " bytes")
                    + "\nConflitos de nome · " + preview.conflicts() + " · " + (spec.conflict() == app.x360pocket.transfer.ConflictPolicy.OVERWRITE ? "substituir existentes" : "preservar existentes")
                    + (preview.invalidItems() == 0 ? "" : "\n" + preview.invalidItems() + " item(ns) inválido(s)")
                    + (preview.examples().isEmpty() ? "" : "\n" + String.join("\n", preview.examples()));
            if (preview.freeBytes() >= 0 && preview.conflicts() == 0 && preview.bytes() > preview.freeBytes()) {
                error(message + "\nEspaço insuficiente.");
                return;
            }
            if (confirm("Revisar transferência", message)) guarded(() -> enqueue(spec));
        });
    }

    void enqueue(JobSpec spec) throws java.io.IOException {
        long id = transfer.submit(spec);
        status.setText("Transferência " + id + " adicionada à fila.");
        tabs.setSelectedComponent(transfer.panel);
        transfer.refresh(true);
        transfer.select(id);
    }

    @FunctionalInterface interface Work<T> { T run(Task<T> task) throws Exception; }
    record Progress(String message, long done, long total) {}

    final class Task<T> extends SwingWorker<T, Void> {
        private final String label;
        private final boolean log;
        private final Work<T> work;
        private final Consumer<T> display;
        private final AtomicBoolean cancel = new AtomicBoolean();
        private final AtomicReference<Progress> update;

        Task(String label, boolean log, Work<T> work, Consumer<T> display) {
            this.label = label;
            this.log = log;
            this.work = work;
            this.display = display;
            update = new AtomicReference<>(new Progress(label, 0, 0));
        }

        boolean cancelled() { return cancel.get(); }

        void update(String message, long done, long total) {
            update.set(new Progress(message, done, total));
        }

        @Override protected T doInBackground() throws Exception { return work.run(this); }

        @Override protected void done() {
            job = null;
            progress.setVisible(false);
            DesktopApp.this.cancel.setEnabled(false);
            try {
                T result = get();
                status.setText("Concluído · " + label);
                if (log) record(label, "Concluído");
                display.accept(result);
            } catch (ExecutionException e) {
                String message = message(e.getCause());
                status.setText(cancelled() ? "Operação cancelada" : "Falha na operação");
                if (log) record(label, message);
                if (!cancelled()) error(message);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                status.setText("Operação interrompida");
            }
        }

    }

    <T> void run(String label, boolean canCancel, boolean log, Work<T> work, Consumer<T> display) {
        if (job != null) {
            error("Aguarde a operação atual terminar.");
            return;
        }
        Task<T> task = new Task<>(label, log, work, display);
        job = task;
        cancel.setEnabled(canCancel);
        status.setText(label);
        progress.setIndeterminate(true);
        progress.setVisible(true);
        task.execute();
    }

    void guarded(Checked action) {
        try {
            action.run();
        } catch (Exception e) {
            error(message(e));
        }
    }

    boolean busy() { return job != null; }

    @FunctionalInterface interface Checked { void run() throws Exception; }

    private static String message(Throwable cause) {
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }

    void error(String message) {
        JOptionPane.showMessageDialog(frame, text(message, 3), "Set360x", JOptionPane.ERROR_MESSAGE);
    }

    boolean confirm(String title, String message) {
        return JOptionPane.showConfirmDialog(frame, text(message, 4), title,
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.OK_OPTION;
    }

    Path choose(String title, int mode) {
        JFileChooser picker = new JFileChooser();
        picker.setDialogTitle(title);
        picker.setFileSelectionMode(mode);
        return picker.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION
                ? picker.getSelectedFile().toPath().toAbsolutePath().normalize() : null;
    }

    JButton pick(String label, JTextField field, int mode) {
        return button(label, () -> {
            Path selected = choose(label, mode);
            if (selected != null) field.setText(selected.toString());
        });
    }

    static Path path(JTextField field, String missing) {
        if (field.getText().isBlank()) throw new IllegalArgumentException(missing);
        return Path.of(field.getText()).toAbsolutePath().normalize();
    }

    static JButton button(String text, Runnable action) {
        return DesktopTheme.action(text, false, action);
    }

    static JButton primary(String text, Runnable action) {
        return DesktopTheme.action(text, true, action);
    }

    static JPanel row(JComponent... components) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEADING, 8, 2));
        row.setOpaque(false);
        for (JComponent component : components) {
            if (component instanceof JCheckBox checkbox) checkbox.setOpaque(false);
            row.add(component);
        }
        return row;
    }

    static JPanel form() {
        JPanel form = DesktopTheme.card(new GridBagLayout(), DesktopTheme.INSET, 12);
        form.setBorder(new EmptyBorder(12, 12, 12, 12));
        return form;
    }

    static void field(JPanel form, int index, String label, JComponent field, JComponent action) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = index;
        c.anchor = GridBagConstraints.LINE_START;
        c.insets = new Insets(4, 2, 4, 8);
        if (!label.isEmpty()) {
            JLabel caption = new JLabel(label);
            caption.setForeground(DesktopTheme.MUTED);
            caption.setLabelFor(field);
            form.add(caption, c);
        }
        if (field instanceof JTextField input) DesktopTheme.fieldStyle(input);
        if (field instanceof JCheckBox checkbox) checkbox.setOpaque(false);
        c.gridx = 1;
        c.gridwidth = action == null ? 2 : 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(field, c);
        if (action != null) {
            c.gridx = 2;
            c.weightx = 0;
            form.add(action, c);
        }
    }

    static JPanel section(String name, String help, JComponent controls, JComponent main) {
        JPanel section = DesktopTheme.card(new BorderLayout(0, 15), DesktopTheme.PANEL, 14);
        section.setBorder(new EmptyBorder(21, 22, 19, 22));
        JPanel heading = new JPanel(new BorderLayout(0, 10));
        heading.setOpaque(false);
        JLabel title = new JLabel(name);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 27f));
        heading.add(title, BorderLayout.NORTH);
        JLabel description = new JLabel(help);
        description.setBorder(new EmptyBorder(0, 0, controls == null ? 0 : 3, 0));
        description.setForeground(DesktopTheme.MUTED);
        heading.add(description);
        if (controls != null) heading.add(controls, BorderLayout.SOUTH);
        section.add(heading, BorderLayout.NORTH);
        section.add(main);
        return section;
    }

    static JTextArea text(String value, int rows) {
        JTextArea area = new JTextArea(value, rows, 46);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setMargin(new java.awt.Insets(12, 13, 12, 13));
        return area;
    }

    static void plainTable(JTable table) {
        DefaultTableCellRenderer cell = new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable data, Object value, boolean selected,
                    boolean focus, int row, int column) {
                putClientProperty("html.disable", true);
                super.getTableCellRendererComponent(data, value, selected, focus, row, column);
                if (!selected) setBackground(row % 2 == 0 ? DesktopTheme.INSET : DesktopTheme.PANEL);
                setBorder(focus
                        ? BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(DesktopTheme.ACCENT),
                                new EmptyBorder(0, 9, 0, 9))
                        : new EmptyBorder(0, 10, 0, 10));
                return this;
            }
        };
        table.setDefaultRenderer(Object.class, cell);
        table.setRowHeight(32);
        table.setShowVerticalLines(false);
        table.setShowHorizontalLines(false);
        if (table.getTableHeader().getDefaultRenderer() instanceof JLabel heading) {
            heading.setHorizontalAlignment(SwingConstants.LEADING);
        }
    }

    static int percent(long done, long total) {
        return total <= 0 ? 0 : (int) Math.min(100, 100.0 * done / total);
    }
}
