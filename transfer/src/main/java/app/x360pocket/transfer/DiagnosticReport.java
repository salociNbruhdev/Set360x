package app.x360pocket.transfer;

import java.util.List;

/** Exporta valores controlados pelo aplicativo. Rótulos, caminhos e mensagens externas ficam fora do relatório. */
public final class DiagnosticReport {
    private DiagnosticReport() { }

    public static String render(String version, String platform, List<JobSnapshot> jobs) {
        StringBuilder out = new StringBuilder("Set360x ").append(version).append(" · ").append(platform)
                .append("\nTransferências: ").append(jobs.size()).append('\n');
        for (JobSnapshot job : jobs) {
            out.append('#').append(job.id).append(' ').append(job.state)
                    .append(" · concluídos=").append(job.doneItems).append('/').append(job.totalItems)
                    .append(" · ignorados=").append(job.skippedItems)
                    .append(" · falhas=").append(job.failedItems)
                    .append(" · bytes=").append(job.doneBytes).append('/').append(job.totalBytes).append('\n');
            var errors = new java.util.EnumMap<TransferException.Kind, Integer>(TransferException.Kind.class);
            for (ItemSnapshot item : job.items) if (item.errorKind != null) errors.merge(item.errorKind, 1, Integer::sum);
            errors.forEach((kind, count) -> out.append("  ").append(kind).append('=').append(count).append('\n'));
        }
        return out.toString();
    }
}
