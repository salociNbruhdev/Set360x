package app.x360pocket.desktop;

import app.x360pocket.ftp.FtpConfig;
import app.x360pocket.transfer.*;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;
import javax.swing.JPasswordField;
import javax.swing.JOptionPane;

/** Persists transfer requests before starting, without storing FTP passwords. */
final class QueueJournal {
    private final DesktopApp app;
    private final TransferQueue queue;
    private final Preferences root;
    private final Map<Long, Stored> jobs = new HashMap<>();

    private record Stored(String key, String ftpHost, AtomicReference<String> secret) {}
    private record Restored(Endpoint endpoint, String host) {}

    QueueJournal(DesktopApp app, TransferQueue queue) {
        this.app = app;
        this.queue = queue;
        root = app.settings.node("pending-transfers-v1");
    }

    long submit(JobSpec request) throws BackingStoreException {
        String key = UUID.randomUUID().toString();
        Preferences saved = root.node(key);
        try {
            saveEndpoint(saved, "source", request.source());
            saveEndpoint(saved, "target", request.destination());
            saved.put("sourcePath", request.sourcePath());
            saved.put("targetPath", request.destinationPath());
            saved.put("label", request.label());
            saved.put("conflict", request.conflict().name());
            saved.put("verify", request.verification().name());
            saved.putBoolean("tempFile", request.usesTempFile());
            saved.putLong("time", System.currentTimeMillis());
            saved.putBoolean("ready", true);
            saved.flush();
            long id = queue.submit(request);
            jobs.put(id, new Stored(key, null, null));
            return id;
        } catch (BackingStoreException | RuntimeException failure) {
            try { remove(key); } catch (BackingStoreException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    List<String> restore() throws BackingStoreException {
        List<String> failures = new ArrayList<>();
        var entries = Arrays.stream(root.childrenNames()).map(root::node).filter(p -> p.getBoolean("ready", false))
                .sorted(Comparator.comparingLong(p -> p.getLong("time", 0))).toList();
        for (Preferences saved : entries) {
            try {
                AtomicReference<String> secret = new AtomicReference<>();
                Restored source = restoreEndpoint(saved, "source", secret);
                Restored target = restoreEndpoint(saved, "target", secret);
                var request = new JobSpec(saved.get("label", "Transferência recuperada"), source.endpoint,
                        required(saved, "sourcePath"), target.endpoint, required(saved, "targetPath"))
                        .conflict(ConflictPolicy.valueOf(required(saved, "conflict")))
                        .verify(VerifyMode.valueOf(required(saved, "verify")))
                        .useTempFile(saved.getBoolean("tempFile", true));
                long id = queue.submitPaused(request);
                jobs.put(id, new Stored(saved.name(), source.host != null ? source.host : target.host, secret));
            } catch (IllegalArgumentException invalid) {
                failures.add(saved.get("label", saved.name()) + " · " + invalid.getMessage());
            }
        }
        return failures;
    }

    boolean unlock(long id, boolean retry) {
        Stored job = jobs.get(id);
        if (job == null || job.ftpHost == null || (!retry && job.secret.get() != null)) return true;
        JPasswordField password = new JPasswordField(22);
        Object[] question = {"Senha FTP para " + job.ftpHost, password};
        if (JOptionPane.showConfirmDialog(app.frame, question, "Retomar FTP", JOptionPane.OK_CANCEL_OPTION)
                != JOptionPane.OK_OPTION) return false;
        char[] entered = password.getPassword();
        try { job.secret.set(new String(entered)); } finally { Arrays.fill(entered, '\0'); }
        return true;
    }

    void reconcile(List<JobSnapshot> snapshots) throws BackingStoreException {
        for (JobSnapshot item : snapshots) {
            if (item.state != JobState.COMPLETED && item.state != JobState.CANCELLED) continue;
            Stored entry = jobs.get(item.id);
            if (entry != null) {
                remove(entry.key);
                jobs.remove(item.id);
            }
        }
    }

    private void remove(String key) throws BackingStoreException {
        if (root.nodeExists(key)) root.node(key).removeNode();
        root.flush();
    }

    private static void saveEndpoint(Preferences p, String key, Endpoint endpoint) {
        if (endpoint instanceof LocalEndpoint local) {
            p.put(key + ".kind", "local");
            p.put(key + ".root", local.root().toString());
        } else if (endpoint instanceof FtpEndpoint ftp) {
            var address = ftp.address();
            p.put(key + ".kind", "ftp");
            p.put(key + ".host", address.host());
            p.putInt(key + ".port", address.port());
            p.put(key + ".user", address.user());
            p.put(key + ".root", address.root());
        } else {
            throw new IllegalArgumentException("O tipo de origem ou destino não pode ser restaurado.");
        }
    }

    private static Restored restoreEndpoint(Preferences p, String key, AtomicReference<String> secret) {
        String rootPath = required(p, key + ".root");
        return switch (required(p, key + ".kind")) {
            case "local" -> new Restored(new LocalEndpoint(Path.of(rootPath)), null);
            case "ftp" -> {
                String host = required(p, key + ".host");
                int port = p.getInt(key + ".port", -1);
                if (port < 1 || port > 65535) throw new IllegalArgumentException("Porta FTP inválida.");
                var config = new FtpConfig(host, port, required(p, key + ".user"), "");
                yield new Restored(new FtpEndpoint(config, rootPath, secret::get), host);
            }
            default -> throw new IllegalArgumentException("Tipo de armazenamento desconhecido.");
        };
    }

    private static String required(Preferences p, String key) {
        String value = p.get(key, null);
        if (value == null) throw new IllegalArgumentException("Campo da fila ausente: " + key);
        return value;
    }
}
