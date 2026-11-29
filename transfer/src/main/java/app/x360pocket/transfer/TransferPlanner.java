package app.x360pocket.transfer;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Expande um arquivo ou pasta de origem na lista de arquivos a copiar (sem copiar nada). */
final class TransferPlanner {
    static final int MAX_DEPTH = 64;
    static final int MAX_ITEMS = 200_000;

    static final class PlannedItem {
        final String rel;
        final String srcPath;
        final String dstPath;
        final long size;
        final String error;
        final TransferException.Kind errorKind;

        PlannedItem(String rel, String srcPath, String dstPath, long size, String error,
                    TransferException.Kind errorKind) {
            this.rel = rel;
            this.srcPath = srcPath;
            this.dstPath = dstPath;
            this.size = size;
            this.error = error;
            this.errorKind = errorKind;
        }
    }

    static final class Plan {
        /** Pastas a criar no destino, relativas a dstPath ("" = a própria pasta de destino). */
        final List<String> dirs = new ArrayList<>();
        final List<PlannedItem> items = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
    }

    private TransferPlanner() { }

    static Plan plan(Endpoint src, String srcPath, String dstPath, BooleanSupplier stop) throws IOException {
        PathUtil.validateRelative(srcPath);
        PathUtil.validateRelative(dstPath);
        EntryInfo root = src.stat(srcPath);
        if (root == null) {
            throw new TransferException(TransferException.Kind.NOT_FOUND, "Origem não encontrada: " + srcPath);
        }
        Plan plan = new Plan();
        if (!root.isDirectory()) {
            String shown = PathUtil.nameOf(srcPath.isEmpty() ? dstPath : srcPath);
            plan.items.add(new PlannedItem(shown, srcPath, dstPath, root.size(), null, null));
            plan.warnings.addAll(src.drainWarnings());
            return plan;
        }
        plan.dirs.add("");
        Deque<String> stack = new ArrayDeque<>();
        Deque<Integer> depths = new ArrayDeque<>();
        stack.push("");
        depths.push(0);
        while (!stack.isEmpty()) {
            if (stop.getAsBoolean()) {
                throw new TransferException(TransferException.Kind.CANCELLED, "Planejamento interrompido.");
            }
            String relDir = stack.pop();
            int depth = depths.pop();
            for (EntryInfo e : src.list(PathUtil.join(srcPath, relDir))) {
                if (stop.getAsBoolean()) {
                    throw new TransferException(TransferException.Kind.CANCELLED, "Planejamento interrompido.");
                }
                if (plan.items.size() + plan.dirs.size() >= MAX_ITEMS) {
                    throw new TransferException(TransferException.Kind.PERMANENT,
                            "Pasta com mais de " + MAX_ITEMS + " entradas; divida a transferência.");
                }
                String rel = PathUtil.join(relDir, e.name());
                try {
                    PathUtil.validateName(e.name());
                } catch (TransferException bad) {
                    plan.items.add(new PlannedItem(rel, null, null, -1, bad.getMessage(), bad.kind()));
                    continue;
                }
                if (e.isDirectory()) {
                    if (depth + 1 > MAX_DEPTH) {
                        plan.items.add(new PlannedItem(rel, null, null, -1,
                                "Pasta mais profunda que " + MAX_DEPTH + " níveis; ignorada.", TransferException.Kind.PERMANENT));
                        continue;
                    }
                    plan.dirs.add(rel);
                    stack.push(rel);
                    depths.push(depth + 1);
                } else {
                    plan.items.add(new PlannedItem(rel, PathUtil.join(srcPath, rel), PathUtil.join(dstPath, rel),
                            e.size(), null, null));
                }
            }
        }
        plan.items.sort((a, b) -> a.rel.compareTo(b.rel));
        plan.warnings.addAll(src.drainWarnings());
        return plan;
    }
}
