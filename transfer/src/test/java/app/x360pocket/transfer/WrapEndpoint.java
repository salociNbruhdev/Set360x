package app.x360pocket.transfer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongConsumer;

/** Endpoint local com falhas injetáveis, só para testes. */
public final class WrapEndpoint implements Endpoint {
    public final LocalEndpoint inner;
    public volatile boolean canPull = true;
    public volatile boolean canPush = true;
    public volatile boolean resume = true;
    /** Lança TRANSIENT depois de N bytes lidos, nas próximas {@code readFailures} leituras. */
    public volatile long failReadsAfter = -1;
    public volatile int readFailures = 0;
    /** Lança IOException comum ("disco cheio") depois de N bytes gravados em arquivos cujo nome contém {@code failWriteName}. */
    public volatile long failWriteAfter = -1;
    public volatile String failWriteName = "";
    public volatile long sizeDelta = 0;
    /** Inverte um byte nesta posição absoluta do arquivo gravado. */
    public volatile long corruptAt = -1;
    public volatile boolean resumeThrows = false;
    /** Se não nulo, vale só para gravação (leitura continua seguindo {@code resume}). */
    public volatile Boolean resumeWrite = null;
    public volatile LongConsumer onRead;
    public volatile List<EntryInfo> extraEntries = new ArrayList<>();
    public final List<Long> readOffsets = Collections.synchronizedList(new ArrayList<>());
    public final List<Long> writeOffsets = Collections.synchronizedList(new ArrayList<>());
    public final AtomicInteger reconnects = new AtomicInteger();

    public WrapEndpoint(Path root) { inner = new LocalEndpoint(root); }

    @Override public String label() { return "wrap:" + inner.label(); }
    @Override public EntryInfo stat(String p) throws IOException { return inner.stat(p); }

    @Override public List<EntryInfo> list(String d) throws IOException {
        List<EntryInfo> l = new ArrayList<>(inner.list(d));
        l.addAll(extraEntries);
        return l;
    }

    @Override public void mkdirs(String d) throws IOException { inner.mkdirs(d); }
    @Override public void delete(String p) throws IOException { inner.delete(p); }
    @Override public void rename(String a, String b) throws IOException { inner.rename(a, b); }

    @Override public long size(String p) throws IOException {
        long s = inner.size(p);
        return s < 0 ? s : s + sizeDelta;
    }

    @Override public boolean supportsResume() { return resume; }
    @Override public boolean supportsResumeWrite() { return resumeWrite != null ? resumeWrite : resume; }
    @Override public boolean canPull() { return canPull; }
    @Override public boolean canPushStream() { return canPush; }
    @Override public void reconnect() { reconnects.incrementAndGet(); }

    @Override public InputStream openRead(String path, long offset) throws IOException {
        readOffsets.add(offset);
        InputStream in = inner.openRead(path, offset);
        final boolean fail = readFailures > 0 && failReadsAfter >= 0;
        if (fail) readFailures--;
        return new InputStream() {
            long pos = offset;
            long readHere = 0;

            @Override public int read() throws IOException {
                byte[] b = new byte[1];
                int n = read(b, 0, 1);
                return n < 0 ? -1 : b[0] & 0xFF;
            }

            @Override public int read(byte[] b, int off, int len) throws IOException {
                if (fail && readHere >= failReadsAfter) {
                    throw new TransferException(TransferException.Kind.TRANSIENT, "Conexão simulada caiu.");
                }
                int n = in.read(b, off, Math.min(len, 65536));
                if (n > 0) {
                    pos += n;
                    readHere += n;
                    LongConsumer hook = onRead;
                    if (hook != null) hook.accept(pos);
                }
                return n;
            }

            @Override public void close() throws IOException { in.close(); }
        };
    }

    @Override public OutputStream openWrite(String path, long offset) throws IOException {
        if (resumeThrows && offset > 0) {
            throw new TransferException(TransferException.Kind.RESUME_UNSUPPORTED, "Retomada recusada (simulada).");
        }
        writeOffsets.add(offset);
        OutputStream out = inner.openWrite(path, offset);
        final boolean failHere = failWriteAfter >= 0 && path.contains(failWriteName);
        return new OutputStream() {
            long pos = offset;
            long wrote = 0;

            @Override public void write(int b) throws IOException { write(new byte[]{(byte) b}, 0, 1); }

            @Override public void write(byte[] b, int off, int len) throws IOException {
                if (failHere && wrote + len > failWriteAfter) {
                    throw new IOException("No space left on device (simulado)");
                }
                byte[] copy = b;
                long c = corruptAt;
                if (c >= pos && c < pos + len) {
                    copy = b.clone();
                    copy[off + (int) (c - pos)] ^= 0x55;
                }
                out.write(copy, off, len);
                pos += len;
                wrote += len;
            }

            @Override public void flush() throws IOException { out.flush(); }
            @Override public void close() throws IOException { out.close(); }
        };
    }
}
