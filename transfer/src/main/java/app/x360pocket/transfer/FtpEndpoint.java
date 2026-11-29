package app.x360pocket.transfer;

import app.x360pocket.ftp.FtpClient;
import app.x360pocket.ftp.FtpConfig;
import app.x360pocket.ftp.FtpEntry;
import app.x360pocket.ftp.FtpException;
import app.x360pocket.ftp.FtpListing;
import app.x360pocket.ftp.FtpProgress;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Servidor FTP (por exemplo o do console) como {@link Endpoint}. {@code basePath} é a raiz no servidor
 * (ex.: "/Hdd1"); os caminhos da fila são relativos a ela. Reconecta sozinho quando a conexão cai.
 * Só FTP simples em modo passivo, como o {@link FtpClient}.
 */
public final class FtpEndpoint implements Endpoint {
    private interface Op<T> { T run(FtpClient c) throws IOException; }

    private final FtpConfig cfg;
    private final String base;
    private final Supplier<String> password;
    private FtpClient client;
    private String cachedDir;
    private List<EntryInfo> cachedList;
    private final Set<String> knownDirs = new HashSet<>();
    private final List<String> warnings = new ArrayList<>();

    public FtpEndpoint(FtpConfig cfg, String basePath) {
        this(cfg, basePath, () -> cfg.password);
    }

    public FtpEndpoint(FtpConfig cfg, String basePath, Supplier<String> password) {
        this.cfg = cfg;
        this.base = basePath == null ? "" : basePath;
        this.password = password;
    }

    public record Address(String host, int port, String user, String root) {}
    public Address address() { return new Address(cfg.host, cfg.port, cfg.user, base); }

    @Override public String label() { return "ftp://" + cfg.host + ":" + cfg.port + base; }
    @Override public String concurrencyRoot() { return "ftp:"; }

    private String abs(String rel) throws TransferException {
        PathUtil.validateRelative(rel);
        String b = base.isEmpty() ? "/" : base;
        return rel.isEmpty() ? b : PathUtil.join(b, rel);
    }

    private FtpClient connected() throws IOException {
        if (client == null || !client.isUsable()) {
            closeClient();
            String secret = password.get();
            if (secret == null) throw new IOException("Informe a senha FTP antes de retomar.");
            FtpClient c = new FtpClient(new FtpConfig(cfg.host, cfg.port, cfg.user, secret,
                    cfg.connectTimeoutMs, cfg.readTimeoutMs, cfg.initialDirectory, cfg.charset));
            try {
                c.connect();
            } catch (IOException | RuntimeException e) {
                c.close();
                throw e;
            }
            client = c;
            invalidate();
            knownDirs.clear();
        }
        return client;
    }

    private void closeClient() {
        if (client != null) {
            client.close();
            client = null;
        }
    }

    private void invalidate() {
        cachedDir = null;
        cachedList = null;
    }

    private <T> T call(Op<T> op) throws TransferException {
        try {
            return op.run(connected());
        } catch (FtpException e) {
            throw map(e);
        } catch (TransferException e) {
            throw e;
        } catch (IOException e) {
            throw new TransferException(TransferException.Kind.TRANSIENT, "Falha de rede: " + e.getMessage(), e);
        }
    }

    static TransferException map(FtpException e) {
        TransferException.Kind k;
        switch (e.kind()) {
            case CONNECTION_FAILED:
            case TIMEOUT:
            case CONNECTION_LOST:
                k = TransferException.Kind.TRANSIENT;
                break;
            case CANCELLED:
                k = TransferException.Kind.CANCELLED;
                break;
            case RESUME_UNSUPPORTED:
                k = TransferException.Kind.RESUME_UNSUPPORTED;
                break;
            case VERIFICATION_FAILED:
                k = TransferException.Kind.VERIFICATION_FAILED;
                break;
            case ALREADY_EXISTS:
                k = TransferException.Kind.ALREADY_EXISTS;
                break;
            case REMOTE_REFUSED:
                k = e.replyCode() == 550 ? TransferException.Kind.NOT_FOUND : TransferException.Kind.PERMANENT;
                break;
            default:
                k = TransferException.Kind.PERMANENT; // AUTH_FAILED, PROTOCOL_ERROR
        }
        return new TransferException(k, e.getMessage(), e);
    }

    @Override
    public EntryInfo stat(String path) throws IOException {
        if (path.isEmpty()) return new EntryInfo("", true, -1);
        String parent = PathUtil.parent(path);
        String name = PathUtil.nameOf(path);
        List<EntryInfo> entries;
        try {
            entries = list(parent);
        } catch (TransferException e) {
            if (e.kind() == TransferException.Kind.NOT_FOUND) return null;
            throw e;
        }
        for (EntryInfo e : entries) if (e.name().equals(name)) return e;
        return null;
    }

    @Override
    public List<EntryInfo> list(String dir) throws IOException {
        String a = abs(dir);
        if (a.equals(cachedDir) && cachedList != null) return cachedList;
        FtpListing l = call(c -> c.list(a));
        List<EntryInfo> out = new ArrayList<>();
        for (FtpEntry e : l.entries()) {
            if (e.name().equals(".") || e.name().equals("..")) continue;
            out.add(new EntryInfo(e.name(), e.isDirectory(), e.isDirectory() ? -1 : e.size()));
        }
        for (String u : l.unparsed()) {
            if (!u.trim().isEmpty()) warnings.add("Linha de listagem não entendida em '" + dir + "': " + u.trim());
        }
        cachedDir = a;
        cachedList = out;
        return out;
    }

    @Override
    public void mkdirs(String dir) throws IOException {
        if (dir.isEmpty()) return;
        PathUtil.validateRelative(dir);
        String cum = "";
        for (String seg : dir.split("/")) {
            cum = PathUtil.join(cum, seg);
            String a = abs(cum);
            if (knownDirs.contains(a)) continue;
            call(c -> {
                c.ensureDirectory(a);
                return null;
            });
            knownDirs.add(a);
            invalidate();
        }
    }

    @Override
    public void delete(String path) throws IOException {
        String a = abs(path);
        try {
            call(c -> {
                c.deleteFile(a);
                return null;
            });
        } catch (TransferException e) {
            if (e.kind() != TransferException.Kind.NOT_FOUND) throw e; // já não existe: objetivo cumprido
        } finally {
            invalidate();
        }
    }

    @Override
    public void rename(String from, String to) throws IOException {
        invalidate(); // última barreira contra sobrescrever: sempre consulta o servidor, nunca o cache
        if (stat(to) != null) {
            throw new TransferException(TransferException.Kind.ALREADY_EXISTS, "Já existe no destino: " + to);
        }
        String a = abs(from);
        String b = abs(to);
        try {
            call(c -> {
                c.rename(a, b);
                return null;
            });
        } finally {
            invalidate();
        }
    }

    @Override
    public long size(String path) throws IOException {
        String a = abs(path);
        long s = call(c -> c.size(a));
        if (s >= 0) return s;
        invalidate(); // sem SIZE: usa a listagem (nova)
        EntryInfo i = stat(path);
        return i == null || i.isDirectory() ? -1 : i.size();
    }

    @Override public boolean supportsResume() { return true; } // confirmado só em tempo de execução (REST)

    private static FtpProgress adapt(TransferProgress p) {
        return new FtpProgress() {
            @Override public void onBytes(long done, long total) { p.onBytes(done, total); }

            @Override public boolean isCancelled() { return p.isCancelled(); }
        };
    }

    @Override
    public void readTo(String path, long offset, OutputStream sink, TransferProgress p) throws IOException {
        String a = abs(path);
        FtpProgress fp = adapt(p);
        call(c -> c.download(a, sink, offset, fp));
    }

    @Override
    public void writeFrom(String path, long offset, InputStream in, long totalSize, TransferProgress p)
            throws IOException {
        String a = abs(path);
        FtpProgress fp = adapt(p);
        try {
            call(c -> c.upload(in, a, offset, totalSize, fp));
        } finally {
            invalidate();
        }
    }

    @Override
    public void refresh() {
        invalidate();
    }

    @Override
    public void reconnect() throws IOException {
        invalidate();
        connected();
    }

    @Override
    public List<String> drainWarnings() {
        List<String> out = new ArrayList<>(warnings);
        warnings.clear();
        return out;
    }

    @Override
    public void close() {
        closeClient();
    }
}
