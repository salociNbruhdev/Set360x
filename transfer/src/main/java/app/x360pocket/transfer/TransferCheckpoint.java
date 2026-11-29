package app.x360pocket.transfer;

import java.util.List;

/** Estado de uma transferência que pode ser gravado fora da fila. Não contém endpoints ou credenciais. */
public record TransferCheckpoint(JobState state, String message, List<String> warnings, List<String> dirs,
                                 List<File> items) {
    public record File(String relative, String source, String destination, long size, ItemState state,
                       long done, VerificationLevel verification, String message,
                       TransferException.Kind error, String partial) {}
}
