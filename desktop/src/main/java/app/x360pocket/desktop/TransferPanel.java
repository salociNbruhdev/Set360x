package app.x360pocket.desktop;

import app.x360pocket.transfer.*;
import java.awt.BorderLayout;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.prefs.BackingStoreException;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

import static app.x360pocket.desktop.DesktopApp.*;

final class TransferPanel {
    final JPanel panel;
    final TransferQueue queue;
    private final QueueJournal journal;
    private final DesktopApp app;
    private final JTextField source = new JTextField();
    private final JTextField destination = new JTextField();
    private final JCheckBox hash = new JCheckBox("Conferir SHA-256 em cópias locais", true);
    private final JCheckBox overwrite = new JCheckBox("Substituir arquivos existentes");
    private final AtomicBoolean changed = new AtomicBoolean(true);
    private final Map<Long, JobState> recorded = new HashMap<>();
    private final QueueModel model = new QueueModel();
    private final JTable table = new JTable(model);

    TransferPanel(DesktopApp app) {
        this.app = app;
        queue = new TransferQueue(null, event -> changed.set(true));
        int initialLimit = Math.max(1, Math.min(4, app.settings.getInt("parallelism", 1)));
        queue.setParallelism(initialLimit);
        JSpinner parallel = new JSpinner(new SpinnerNumberModel(initialLimit, 1, 4, 1));
        parallel.addChangeListener(event -> {
            int limit = (Integer) parallel.getValue();
            queue.setParallelism(limit);
            app.settings.putInt("parallelism", limit);
        });
        journal = new QueueJournal(app, queue);
        JPanel controls = form();
        field(controls, 0, "Origem local", source,
                app.pick("Escolher origem…", source, JFileChooser.FILES_AND_DIRECTORIES));
        field(controls, 1, "Pasta de destino", destination,
                app.pick("Escolher destino…", destination, JFileChooser.DIRECTORIES_ONLY));
        field(controls, 2, "", row(hash, overwrite,
                primary("Copiar", () -> app.guarded(this::copy))), null);
        field(controls, 3, "Transferências simultâneas", parallel, null);
        plainTable(table);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(0).setPreferredWidth(30);
        table.getColumnModel().getColumn(1).setPreferredWidth(245);
        JPanel queueView = new JPanel(new BorderLayout(0, 8));
        queueView.add(new JScrollPane(table));
        queueView.add(row(button("Pausar", () -> act(queue::pause)),
                button("Retomar", () -> act(id -> !journal.unlock(id, false) || queue.resume(id))),
                button("Cancelar", this::cancel),
                button("Repetir falhas", () -> act(id -> !journal.unlock(id, true) || queue.retryFailed(id))),
                button("Ver detalhes", this::details)), BorderLayout.SOUTH);
        panel = section("Arquivos e fila de transferências",
                "Use pastas locais ou mídias montadas pelo sistema. As transferências FTP também aparecem aqui.",
                controls, queueView);
    }

    private void copy() throws IOException {
        Path from = localSource(path(source, "Escolha um arquivo ou uma pasta de origem."));
        Path to = localDirectory(path(destination, "Escolha uma pasta de destino."));
        String name = from.getFileName().toString();
        Path target = to.resolve(name);
        if (target.startsWith(from) || (Files.exists(target) && Files.isSameFile(from, target))) {
            throw new IOException("O destino precisa ficar fora da origem.");
        }
        ConflictPolicy policy = overwrite.isSelected() ? ConflictPolicy.OVERWRITE : ConflictPolicy.SKIP_SAME_SIZE;
        app.previewAndEnqueue(new JobSpec("Cópia de " + name, new LocalEndpoint(from.getParent()), name,
                new LocalEndpoint(to), name).conflict(policy).verify(hash.isSelected() ? VerifyMode.HASH : VerifyMode.SIZE));
    }

    static Path localSource(Path path) throws IOException {
        Path real = path.toRealPath();
        if (Files.isSymbolicLink(path) || real.getFileName() == null
                || !(Files.isRegularFile(real) || Files.isDirectory(real))) {
            throw new IOException("Escolha um arquivo ou uma subpasta comum.");
        }
        PathUtil.validateName(real.getFileName().toString());
        return real;
    }

    static Path localDirectory(Path path) throws IOException {
        Path real = path.toRealPath();
        if (!Files.isDirectory(real)) throw new IOException("Escolha uma pasta: " + path);
        return real;
    }

    boolean hasPending() {
        return queue.snapshots().stream().anyMatch(job -> !job.state.isTerminal() && job.state != JobState.PAUSED);
    }

    long submit(JobSpec spec) throws IOException {
        try {
            return journal.submit(spec);
        } catch (BackingStoreException e) {
            throw new IOException("Não foi possível salvar a transferência.", e);
        }
    }

    void restore() {
        app.guarded(() -> {
            var failures = journal.restore();
            for (JobSnapshot job : queue.snapshots()) {
                if (job.state.isTerminal()) recorded.put(job.id, job.state);
            }
            changed.set(true);
            if (!failures.isEmpty()) app.error("Falha ao restaurar parte da fila:\n" + String.join("\n", failures));
        });
    }

    void reconcile() throws IOException {
        journal.reconcile(queue.snapshots());
    }

    private boolean needsRender = true;

    void refresh(boolean visible) {
        if (changed.getAndSet(false)) {
            needsRender = true;
            var snapshots = queue.snapshots();
            app.guarded(() -> journal.reconcile(snapshots));
            for (JobSnapshot job : snapshots) {
                JobState previous = recorded.put(job.id, job.state);
                if (job.state.isTerminal() && previous != job.state) {
                    app.record(job.label, label(job.state) + (job.message == null ? "" : " · " + job.message));
                }
            }
        }
        if (visible && needsRender) {
            long selected = selected();
            model.rows = queue.snapshots();
            model.fireTableDataChanged();
            select(selected);
            needsRender = false;
        }
    }

    void select(long id) {
        for (int i = 0; i < model.rows.size(); i++) {
            if (model.rows.get(i).id == id) {
                table.setRowSelectionInterval(i, i);
                return;
            }
        }
    }

    private long selected() {
        int index = table.getSelectedRow();
        return index < 0 ? -1 : model.rows.get(index).id;
    }

    private void act(java.util.function.LongPredicate action) {
        long id = selected();
        if (id < 0) app.error("Selecione uma transferência na fila.");
        else if (!action.test(id)) app.error("Esta ação não está disponível para o estado da transferência.");
    }

    private void cancel() {
        long id = selected();
        if (id < 0) {
            app.error("Selecione uma transferência na fila.");
            return;
        }
        app.<Boolean>run("Cancelamento da transferência", false, false, task -> queue.cancel(id), cancelled -> {
            if (!cancelled) app.error("A transferência já terminou.");
        });
    }

    private void details() {
        long id = selected();
        if (id < 0) {
            app.error("Selecione uma transferência na fila.");
            return;
        }
        app.<String>run("Leitura da fila", false, false, task -> {
            JobSnapshot job = queue.snapshot(id);
            StringBuilder result = new StringBuilder(job.label).append('\n').append(label(job.state));
            if (job.message != null) result.append('\n').append(job.message);
            if (job.currentItem != null) result.append("\nArquivo atual: ").append(job.currentItem);
            for (String warning : job.warnings) result.append('\n').append(warning);
            result.append("\n\n").append(job.doneItems).append(" concluído(s), ").append(job.skippedItems)
                    .append(" ignorado(s), ").append(job.failedItems).append(" com falha.\n");
            for (ItemSnapshot item : job.items) {
                result.append('\n').append(item.path).append(" · ").append(item.state);
                if (item.verification != null) result.append(" · ").append(item.verification);
                if (item.message != null) result.append(" · ").append(item.message);
            }
            return result.toString();
        }, message -> {
            var job = queue.snapshot(id);
            if (job.state == JobState.FAILED || job.state == JobState.COMPLETED_WITH_ERRORS) {
                Object[] options = {"Fechar", "Repetir falhas"};
                int action = JOptionPane.showOptionDialog(app.frame, new JScrollPane(text(message, 16)),
                        "Detalhes da transferência", JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE,
                        null, options, options[0]);
                if (action == 1) act(jobId -> !journal.unlock(jobId, true) || queue.retryFailed(jobId));
            } else {
                JOptionPane.showMessageDialog(app.frame, new JScrollPane(text(message, 16)),
                        "Detalhes da transferência", JOptionPane.INFORMATION_MESSAGE);
            }
        });
    }

    private static String label(JobState state) {
        return switch (state) {
            case QUEUED -> "Na fila";
            case PLANNING -> "Planejando";
            case RUNNING -> "Transferindo";
            case PAUSED -> "Pausado";
            case COMPLETED -> "Concluído";
            case COMPLETED_WITH_ERRORS -> "Concluído com falhas";
            case FAILED -> "Falhou";
            case CANCELLED -> "Cancelado";
        };
    }

    private static final class QueueModel extends AbstractTableModel {
        private static final long serialVersionUID = 1L;
        private final String[] columns = {"ID", "Operação", "Estado", "Progresso", "Arquivos"};
        private List<JobSnapshot> rows = List.of();
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public Object getValueAt(int row, int column) {
            JobSnapshot job = rows.get(row);
            return switch (column) {
                case 0 -> job.id;
                case 1 -> job.label;
                case 2 -> label(job.state);
                case 3 -> {
                    String progress = job.totalBytes > 0 ? percent(job.doneBytes, job.totalBytes) + "%" : "—";
                    if (job.bytesPerSecond > 0) {
                        progress += " · " + (job.bytesPerSecond / 1024) + " KiB/s";
                        if (job.remainingSeconds >= 0) progress += " · ~" + job.remainingSeconds + " s";
                    }
                    yield progress;
                }
                default -> (job.doneItems + job.skippedItems + job.failedItems) + " / " + job.totalItems;
            };
        }
    }
}
