package app.x360pocket.transfer;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Formato local versionado, sem serialização de objetos Java. */
public final class CheckpointCodec {
    private static final int VERSION = 1;

    private CheckpointCodec() {}

    public static void write(DataOutput out, TransferCheckpoint state) throws IOException {
        out.writeInt(VERSION);
        out.writeUTF(state.state().name());
        optional(out, state.message());
        texts(out, state.warnings());
        out.writeBoolean(state.dirs() != null);
        if (state.dirs() != null) texts(out, state.dirs());
        out.writeInt(state.items().size());
        for (TransferCheckpoint.File file : state.items()) {
            out.writeUTF(file.relative());
            optional(out, file.source());
            optional(out, file.destination());
            out.writeLong(file.size());
            out.writeUTF(file.state().name());
            out.writeLong(file.done());
            optional(out, file.verification() == null ? null : file.verification().name());
            optional(out, file.message());
            optional(out, file.error() == null ? null : file.error().name());
            optional(out, file.partial());
        }
    }

    public static TransferCheckpoint read(DataInput in) throws IOException {
        if (in.readInt() != VERSION) throw new IOException("Versão do histórico de transferências desconhecida.");
        JobState state = JobState.valueOf(in.readUTF());
        String message = optional(in);
        List<String> warnings = texts(in);
        List<String> dirs = in.readBoolean() ? texts(in) : null;
        int count = length(in);
        List<TransferCheckpoint.File> files = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            files.add(new TransferCheckpoint.File(in.readUTF(), optional(in), optional(in), in.readLong(),
                    ItemState.valueOf(in.readUTF()), in.readLong(), enumValue(VerificationLevel.class, optional(in)),
                    optional(in), enumValue(TransferException.Kind.class, optional(in)), optional(in)));
        }
        return new TransferCheckpoint(state, message, warnings, dirs, files);
    }

    private static void optional(DataOutput out, String value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) out.writeUTF(value);
    }

    private static String optional(DataInput in) throws IOException {
        return in.readBoolean() ? in.readUTF() : null;
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String name) {
        return name == null ? null : Enum.valueOf(type, name);
    }

    private static void texts(DataOutput out, List<String> values) throws IOException {
        out.writeInt(values.size());
        for (String value : values) out.writeUTF(value);
    }

    private static List<String> texts(DataInput in) throws IOException {
        int count = length(in);
        List<String> values = new ArrayList<>(count);
        for (int i = 0; i < count; i++) values.add(in.readUTF());
        return values;
    }

    private static int length(DataInput in) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > 1_000_000) throw new IOException("Histórico de transferências inválido.");
        return count;
    }
}
