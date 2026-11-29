package app.x360pocket.transfer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Inspeciona o trabalho sem criar ou alterar arquivos. A fila revalida o destino ao executar. */
public record TransferPreview(String source, String destination, int files, long bytes, int unknownSizes,
                              long freeBytes, int conflicts, List<String> examples, int invalidItems) {
    public static TransferPreview inspect(JobSpec job, BooleanSupplier cancelled) throws IOException {
        Endpoint src = job.source();
        Endpoint dst = job.destination();
        try {
            src.refresh();
            dst.refresh();
            TransferPlanner.Plan plan = TransferPlanner.plan(src, job.sourcePath(), job.destinationPath(), cancelled);
            long bytes = 0;
            int unknown = 0, conflicts = 0, invalid = 0;
            List<String> examples = new ArrayList<>();
            for (String dir : plan.dirs) {
                String path = PathUtil.join(job.destinationPath(), dir);
                if (path.isEmpty()) continue;
                checkCancelled(cancelled);
                EntryInfo entry = dst.stat(path);
                if (entry != null && !entry.isDirectory()) {
                    conflicts++;
                    if (examples.size() < 10) examples.add(path + " (arquivo ocupa a pasta)");
                }
            }
            for (TransferPlanner.PlannedItem item : plan.items) {
                checkCancelled(cancelled);
                if (item.error != null) {
                    invalid++;
                    continue;
                }
                if (item.size < 0) unknown++;
                else bytes = Math.addExact(bytes, item.size);
                EntryInfo entry = dst.stat(item.dstPath);
                if (entry != null) {
                    conflicts++;
                    if (examples.size() < 10) examples.add(item.dstPath);
                }
            }
            long free;
            try {
                free = dst.usableSpace();
            } catch (IOException | SecurityException unavailable) {
                free = -1;
            }
            return new TransferPreview(fullPath(src, job.sourcePath()), fullPath(dst, job.destinationPath()),
                    plan.items.size() - invalid, bytes, unknown, free, conflicts, List.copyOf(examples), invalid);
        } finally {
            try { src.close(); } finally { dst.close(); }
        }
    }

    private static String fullPath(Endpoint endpoint, String path) {
        if (endpoint instanceof LocalEndpoint local) return local.root().resolve(path).toString();
        return path.isEmpty() ? endpoint.label() : PathUtil.join(endpoint.label(), path);
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws IOException {
        if (cancelled.getAsBoolean()) throw new TransferException(TransferException.Kind.CANCELLED, "Prévia cancelada.");
    }
}
