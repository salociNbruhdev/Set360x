package app.x360pocket.transfer;

import java.io.IOException;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Ferramentas de leitura para comparar, verificar e encontrar cópias idênticas. */
public final class FileAudit {
    private FileAudit() { }

    public static String compare(Endpoint source, Endpoint target, boolean verify, BooleanSupplier stop) throws IOException {
        try (source; target) {
            var left = TransferPlanner.plan(source, "", "", stop);
            var right = TransferPlanner.plan(target, "", "", stop);
            Map<String, TransferPlanner.PlannedItem> destination = new HashMap<>();
            for (var file : right.items) if (file.error == null) destination.put(file.rel, file);
            Report report = new Report();
            int missing = 0, different = 0, equal = 0, extra = 0, errors = 0;
            for (var file : left.items) {
                check(stop);
                if (file.error != null) {
                    errors++;
                    report.line("Inválido na biblioteca · " + file.rel);
                    continue;
                }
                var other = destination.remove(file.rel);
                if (other == null) {
                    missing++;
                    report.line("Falta no destino · " + file.rel);
                    continue;
                }
                try {
                    if ((file.size >= 0 && other.size >= 0 && file.size != other.size)
                            || verify && !hash(source, file.srcPath, stop).equals(hash(target, other.srcPath, stop))) {
                        different++;
                        report.line("Diferente · " + file.rel);
                    } else if (verify || file.size >= 0 && other.size >= 0) {
                        equal++;
                    } else {
                        errors++;
                        report.line("Tamanho indisponível · " + file.rel);
                    }
                } catch (IOException e) {
                    check(stop);
                    errors++;
                    report.line("Falha na leitura · " + file.rel);
                }
            }
            for (var file : right.items) {
                check(stop);
                if (file.error != null) {
                    errors++;
                    report.line("Inválido no destino · " + file.rel);
                } else if (destination.containsKey(file.rel)) {
                    extra++;
                    report.line("Só no destino · " + file.rel);
                }
            }
            return report.finish((verify ? "Verificação SHA-256" : "Comparação por caminho e tamanho")
                    + "\nCorrespondentes: " + equal + " · faltam: " + missing + " · diferentes: " + different
                    + " · só no destino: " + extra + " · inconclusivos: " + errors);
        }
    }

    public static String duplicates(Endpoint source, BooleanSupplier stop) throws IOException {
        try (source) {
            var plan = TransferPlanner.plan(source, "", "", stop);
            Map<Long, Integer> sizes = new HashMap<>();
            for (var file : plan.items) if (file.error == null) sizes.merge(file.size, 1, Integer::sum);
            Map<String, String> hashes = new HashMap<>();
            Report report = new Report();
            int duplicates = 0, errors = 0;
            for (var file : plan.items) {
                check(stop);
                if (file.error != null) {
                    errors++;
                    report.line("Inválido · " + file.rel);
                    continue;
                }
                if (!sizes.containsKey(-1L) && sizes.get(file.size) < 2) continue;
                try {
                    String digest = hash(source, file.srcPath, stop);
                    String first = hashes.putIfAbsent(digest, file.rel);
                    if (first != null) {
                        duplicates++;
                        report.line("Idêntico por SHA-256 · " + file.rel + " ↔ " + first);
                    }
                } catch (IOException e) {
                    check(stop);
                    errors++;
                    report.line("Falha na leitura · " + file.rel);
                }
            }
            return report.finish(duplicates + " duplicado(s) · " + errors + " inconclusivo(s)");
        }
    }

    public static String sha256(Endpoint source, String file, BooleanSupplier stop) throws IOException {
        try (source) { return hash(source, file, stop); }
    }

    private static String hash(Endpoint source, String file, BooleanSupplier stop) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var out = new DigestOutputStream(new OutputStream() {
                @Override public void write(int value) { }
                @Override public void write(byte[] bytes, int offset, int length) { }
            }, digest)) {
                source.readTo(file, 0, out, new TransferProgress() {
                    @Override public boolean isCancelled() { return stop.getAsBoolean(); }
                });
            }
            check(stop);
            StringBuilder result = new StringBuilder(64);
            for (byte value : digest.digest()) {
                result.append(Character.forDigit((value >>> 4) & 15, 16));
                result.append(Character.forDigit(value & 15, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void check(BooleanSupplier stop) throws TransferException {
        if (stop.getAsBoolean()) throw new TransferException(TransferException.Kind.CANCELLED, "Inspeção cancelada.");
    }

    private static final class Report {
        private final List<String> details = new ArrayList<>();
        private int omitted;

        void line(String row) {
            if (details.size() < 300) details.add(row);
            else omitted++;
        }

        String finish(String summary) {
            if (details.isEmpty()) return summary;
            String result = summary + "\n\n" + String.join("\n", details);
            return omitted == 0 ? result : result + "\nMais " + omitted + " ocorrência(s).";
        }
    }
}
