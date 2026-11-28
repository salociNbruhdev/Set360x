package app.x360pocket.ftp;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cliente FTP (RFC 959 + MLSD/SIZE/REST), somente modo passivo, sem criptografia (não é FTPS/SFTP).
 * Não é thread-safe. Depois de falha ou cancelamento no meio de uma transferência a conexão é
 * encerrada: crie outra instância.
 */
public final class FtpClient implements Closeable {
    private static final Pattern PASV = Pattern.compile("(\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)");
    private static final int CHUNK = 64 * 1024;

    /** Recebe cada comando enviado; PASS aparece mascarado. */
    public interface CommandLog {
        void line(String line);
    }

    private final FtpConfig cfg;
    private CommandLog log = line -> { };
    private Socket control;
    private BufferedReader in;
    private OutputStream out;
    private boolean broken;
    private Boolean mlsdSupported;
    private Boolean sizeSupported;

    public FtpClient(FtpConfig cfg) {
        this.cfg = cfg;
    }

    public void setCommandLog(CommandLog log) {
        this.log = log;
    }

    private static final class Reply {
        final int code;
        final String text;

        Reply(int code, String text) {
            this.code = code;
            this.text = text;
        }
    }

    // ---------------- conexão ----------------

    public void connect() throws IOException {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(cfg.host, cfg.port), cfg.connectTimeoutMs);
        } catch (SocketTimeoutException e) {
            closeQuietly(s);
            throw new FtpException(FtpException.Kind.TIMEOUT,
                    "Tempo esgotado ao conectar em " + cfg.host + ":" + cfg.port + ". Verifique o IP e se o console está ligado na mesma rede.");
        } catch (UnknownHostException e) {
            closeQuietly(s);
            throw new FtpException(FtpException.Kind.CONNECTION_FAILED, "Endereço não encontrado: " + cfg.host + ".");
        } catch (ConnectException | NoRouteToHostException e) {
            closeQuietly(s);
            throw new FtpException(FtpException.Kind.CONNECTION_FAILED,
                    "Não foi possível conectar em " + cfg.host + ":" + cfg.port
                            + " (porta fechada ou console inacessível). Confira o servidor FTP no console.");
        } catch (IOException e) {
            closeQuietly(s);
            throw new FtpException(FtpException.Kind.CONNECTION_FAILED, "Falha de rede: " + e.getMessage());
        }
        control = s;
        s.setSoTimeout(cfg.readTimeoutMs);
        in = new BufferedReader(new InputStreamReader(s.getInputStream(), cfg.charset));
        out = s.getOutputStream();
        Reply banner = readReply();
        if (banner.code != 220) {
            throw new FtpException(FtpException.Kind.PROTOCOL_ERROR,
                    "O servidor não respondeu como FTP (resposta " + banner.code + ").", banner.code);
        }
        login();
        expect(command("TYPE I"), 200, "TYPE I");
        if (!cfg.initialDirectory.isEmpty()) {
            expect(command("CWD " + cfg.initialDirectory), 250, "CWD");
        }
    }

    private void login() throws IOException {
        Reply r = command("USER " + cfg.user);
        if (r.code == 331 || r.code == 332) {
            r = commandMasked("PASS " + cfg.password, "PASS ****");
        }
        if (r.code == 230) {
            return;
        }
        if (r.code == 530 || r.code == 331 || r.code == 332) {
            throw new FtpException(FtpException.Kind.AUTH_FAILED, "Usuário ou senha incorretos.", r.code);
        }
        throw new FtpException(FtpException.Kind.PROTOCOL_ERROR,
                "Login recusado (" + r.code + "): " + r.text, r.code);
    }

    @Override
    public void close() {
        if (control == null) {
            return;
        }
        if (!broken) {
            try {
                out.write("QUIT\r\n".getBytes(cfg.charset));
                out.flush();
            } catch (IOException ignored) {
                // melhor esforço
            }
        }
        closeQuietly(control);
        control = null;
    }

    public boolean isUsable() {
        return control != null && !broken;
    }

    // ---------------- navegação e gerenciamento ----------------

    public String pwd() throws IOException {
        Reply r = expect(command("PWD"), 257, "PWD");
        int a = r.text.indexOf('"');
        int b = r.text.lastIndexOf('"');
        return a >= 0 && b > a ? r.text.substring(a + 1, b) : r.text;
    }

    public void cwd(String path) throws IOException {
        expect(command("CWD " + path), 250, "CWD");
    }

    public void mkdir(String path) throws IOException {
        expect(command("MKD " + path), 257, "MKD");
    }

    /** Cria a pasta se não existir. Se MKD for recusado mas a pasta já existe, considera ok. */
    public void ensureDirectory(String path) throws IOException {
        Reply r = command("MKD " + path);
        if (r.code == 257) {
            return;
        }
        String before = pwd();
        Reply c = command("CWD " + path);
        if (c.code == 250) {
            command("CWD " + before);
            return;
        }
        throw refused("MKD", r);
    }

    public void deleteFile(String path) throws IOException {
        expect(command("DELE " + path), 250, "DELE");
    }

    public void removeDirectory(String path) throws IOException {
        expect(command("RMD " + path), 250, "RMD");
    }

    public void rename(String from, String to) throws IOException {
        expect(command("RNFR " + from), 350, "RNFR");
        expect(command("RNTO " + to), 250, "RNTO");
    }

    /** Tamanho em bytes, ou -1 se o servidor não suporta SIZE ou o arquivo não existe. */
    public long size(String path) throws IOException {
        if (Boolean.FALSE.equals(sizeSupported)) {
            return -1;
        }
        Reply r = command("SIZE " + path);
        if (r.code == 213) {
            sizeSupported = Boolean.TRUE;
            try {
                return Long.parseLong(r.text.trim());
            } catch (NumberFormatException e) {
                throw new FtpException(FtpException.Kind.PROTOCOL_ERROR, "Resposta SIZE inválida: " + r.text, r.code);
            }
        }
        if (r.code == 500 || r.code == 502 || r.code == 504) {
            sizeSupported = Boolean.FALSE;
        }
        return -1;
    }

    public boolean sizeCommandSupported() {
        return !Boolean.FALSE.equals(sizeSupported);
    }

    public FtpListing list(String path) throws IOException {
        if (!Boolean.FALSE.equals(mlsdSupported)) {
            List<String> lines = new ArrayList<>();
            Reply r = dataCommand(path.isEmpty() ? "MLSD" : "MLSD " + path, lines, true);
            if (r != null) {
                mlsdSupported = Boolean.TRUE;
                return FtpListParser.parseLines(lines, true);
            }
            mlsdSupported = Boolean.FALSE;
        }
        List<String> lines = new ArrayList<>();
        dataCommand(path.isEmpty() ? "LIST" : "LIST " + path, lines, false);
        return FtpListParser.parseLines(lines, false);
    }

    /**
     * Executa um comando com canal de dados e lê linhas. Com {@code tolerateUnsupported}, devolve null
     * quando o servidor responde que o comando não existe (500/501/502/504).
     */
    private Reply dataCommand(String cmd, List<String> lines, boolean tolerateUnsupported) throws IOException {
        Socket d = openPassive();
        try {
            Reply r = command(cmd);
            if (r.code != 150 && r.code != 125) {
                closeQuietly(d);
                if (tolerateUnsupported && (r.code == 500 || r.code == 501 || r.code == 502 || r.code == 504)) {
                    return null;
                }
                throw refused(cmd.split(" ")[0], r);
            }
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (InputStream is = d.getInputStream()) {
                byte[] b = new byte[8192];
                int n;
                while ((n = is.read(b)) > 0) {
                    buf.write(b, 0, n);
                }
            } catch (SocketTimeoutException e) {
                throw fail(FtpException.Kind.TIMEOUT, "Tempo esgotado lendo a listagem.", e);
            }
            for (String line : new String(buf.toByteArray(), cfg.charset).split("\n")) {
                lines.add(line);
            }
            Reply done = readReply();
            if (done.code != 226 && done.code != 250) {
                throw refused(cmd.split(" ")[0], done);
            }
            return done;
        } catch (IOException e) {
            closeQuietly(d);
            throw markBroken(e);
        }
    }

    // ---------------- transferências ----------------

    /**
     * Envia {@code data} (a partir do ponto atual do stream) para {@code remotePath}.
     * Se {@code offset > 0}, retoma com REST: o chamador deve ter posicionado o stream em {@code offset}.
     * {@code totalSize} é o tamanho final esperado do arquivo remoto.
     */
    public Verification upload(InputStream data, String remotePath, long offset, long totalSize, FtpProgress p)
            throws IOException {
        if (offset > 0) {
            Reply r = command("REST " + offset);
            if (r.code != 350) {
                throw new FtpException(FtpException.Kind.RESUME_UNSUPPORTED,
                        "O servidor não suporta retomar envios (REST).", r.code);
            }
        }
        Socket d = openPassive();
        try {
            Reply r = command("STOR " + remotePath);
            if (r.code != 150 && r.code != 125) {
                closeQuietly(d);
                throw refused("STOR", r);
            }
            long done = offset;
            p.onBytes(done, totalSize);
            OutputStream os = d.getOutputStream();
            byte[] buf = new byte[CHUNK];
            int n;
            while ((n = data.read(buf)) > 0) {
                if (p.isCancelled()) {
                    throw new FtpException(FtpException.Kind.CANCELLED, "Envio cancelado.");
                }
                os.write(buf, 0, n);
                done += n;
                p.onBytes(done, totalSize);
            }
            os.flush();
            d.close();
            Reply fin = readReply();
            if (fin.code != 226 && fin.code != 250) {
                throw refused("STOR", fin);
            }
        } catch (FtpException e) {
            closeQuietly(d);
            markBroken(e);
            throw e;
        } catch (SocketException e) {
            closeQuietly(d);
            throw markBroken(fail(FtpException.Kind.CONNECTION_LOST, "Conexão perdida durante o envio.", e));
        } catch (IOException e) {
            closeQuietly(d);
            throw markBroken(e);
        }
        long remote = size(remotePath);
        if (remote < 0) {
            return Verification.UNVERIFIABLE;
        }
        if (remote != totalSize) {
            throw new FtpException(FtpException.Kind.VERIFICATION_FAILED,
                    "Tamanho no console (" + remote + ") difere do enviado (" + totalSize + ").");
        }
        return Verification.SIZE_MATCHED;
    }

    /**
     * Baixa {@code remotePath} para {@code sink} a partir de {@code offset} (REST se &gt; 0).
     * O chamador deve abrir {@code sink} em modo append quando offset &gt; 0.
     */
    public Verification download(String remotePath, OutputStream sink, long offset, FtpProgress p)
            throws IOException {
        long total = size(remotePath);
        if (offset > 0) {
            Reply r = command("REST " + offset);
            if (r.code != 350) {
                throw new FtpException(FtpException.Kind.RESUME_UNSUPPORTED,
                        "O servidor não suporta retomar downloads (REST).", r.code);
            }
        }
        Socket d = openPassive();
        long done = offset;
        try {
            Reply r = command("RETR " + remotePath);
            if (r.code != 150 && r.code != 125) {
                closeQuietly(d);
                throw refused("RETR", r);
            }
            p.onBytes(done, total);
            try (InputStream is = d.getInputStream()) {
                byte[] buf = new byte[CHUNK];
                int n;
                while ((n = is.read(buf)) > 0) {
                    if (p.isCancelled()) {
                        throw new FtpException(FtpException.Kind.CANCELLED, "Download cancelado.");
                    }
                    sink.write(buf, 0, n);
                    done += n;
                    p.onBytes(done, total);
                }
            }
            sink.flush();
            Reply fin = readReply();
            if (fin.code != 226 && fin.code != 250) {
                throw refused("RETR", fin);
            }
        } catch (FtpException e) {
            closeQuietly(d);
            markBroken(e);
            throw e;
        } catch (SocketTimeoutException e) {
            closeQuietly(d);
            throw markBroken(fail(FtpException.Kind.TIMEOUT, "Tempo esgotado durante o download.", e));
        } catch (SocketException e) {
            closeQuietly(d);
            throw markBroken(fail(FtpException.Kind.CONNECTION_LOST, "Conexão perdida durante o download.", e));
        } catch (IOException e) {
            closeQuietly(d);
            throw markBroken(e);
        }
        if (total < 0) {
            return Verification.UNVERIFIABLE;
        }
        if (done != total) {
            broken = true;
            throw new FtpException(FtpException.Kind.CONNECTION_LOST,
                    "Download incompleto: " + done + " de " + total + " bytes.");
        }
        return Verification.SIZE_MATCHED;
    }

    // ---------------- baixo nível ----------------

    private Socket openPassive() throws IOException {
        Reply r = command("PASV");
        if (r.code != 227) {
            throw new FtpException(FtpException.Kind.REMOTE_REFUSED,
                    "O servidor não aceitou modo passivo (resposta " + r.code + "). Modo ativo não é suportado.", r.code);
        }
        Matcher m = PASV.matcher(r.text);
        if (!m.find()) {
            throw new FtpException(FtpException.Kind.PROTOCOL_ERROR, "Resposta PASV inválida: " + r.text, r.code);
        }
        int port;
        try {
            int high = Integer.parseInt(m.group(5));
            int low = Integer.parseInt(m.group(6));
            if (high > 255 || low > 255 || high + low == 0) throw new NumberFormatException();
            port = high * 256 + low;
        } catch (NumberFormatException e) {
            throw new FtpException(FtpException.Kind.PROTOCOL_ERROR, "Porta PASV inválida.", r.code);
        }
        Socket d = new Socket();
        try {
            // usa o host da conexão de controle: servidores atrás de NAT costumam anunciar IP errado
            d.connect(new InetSocketAddress(cfg.host, port), cfg.connectTimeoutMs);
            d.setSoTimeout(cfg.readTimeoutMs);
        } catch (IOException e) {
            closeQuietly(d);
            throw markBroken(fail(FtpException.Kind.CONNECTION_FAILED,
                    "Não foi possível abrir o canal de dados (porta " + port + ").", e));
        }
        return d;
    }

    private Reply command(String line) throws IOException {
        return send(line, line);
    }

    private Reply commandMasked(String line, String shown) throws IOException {
        return send(line, shown);
    }

    private Reply send(String line, String shown) throws IOException {
        if (line.indexOf('\r') >= 0 || line.indexOf('\n') >= 0 || line.indexOf(0) >= 0) {
            throw new FtpException(FtpException.Kind.PROTOCOL_ERROR, "A entrada contém caracteres incompatíveis com FTP.");
        }
        log.line(shown);
        try {
            out.write((line + "\r\n").getBytes(cfg.charset));
            out.flush();
        } catch (IOException e) {
            throw markBroken(fail(FtpException.Kind.CONNECTION_LOST, "Conexão perdida ao enviar comando.", e));
        }
        return readReply();
    }

    private Reply readReply() throws IOException {
        try {
            String line = in.readLine();
            if (line == null) {
                throw markBroken(new FtpException(FtpException.Kind.CONNECTION_LOST, "O servidor encerrou a conexão."));
            }
            if (line.length() < 3 || !Character.isDigit(line.charAt(0))) {
                throw markBroken(new FtpException(FtpException.Kind.PROTOCOL_ERROR, "Resposta inválida do servidor."));
            }
            int code = Integer.parseInt(line.substring(0, 3));
            StringBuilder text = new StringBuilder(line.length() > 4 ? line.substring(4) : "");
            if (line.length() > 3 && line.charAt(3) == '-') {
                String prefix = line.substring(0, 3) + " ";
                while (true) {
                    String next = in.readLine();
                    if (next == null) {
                        throw markBroken(new FtpException(FtpException.Kind.CONNECTION_LOST, "O servidor encerrou a conexão."));
                    }
                    text.append('\n').append(next);
                    if (next.startsWith(prefix)) {
                        break;
                    }
                }
            }
            return new Reply(code, text.toString());
        } catch (SocketTimeoutException e) {
            throw markBroken(fail(FtpException.Kind.TIMEOUT, "O servidor não respondeu a tempo.", e));
        } catch (FtpException e) {
            throw e;
        } catch (IOException e) {
            throw markBroken(fail(FtpException.Kind.CONNECTION_LOST, "Conexão perdida: " + e.getMessage(), e));
        }
    }

    private Reply expect(Reply r, int code, String what) throws FtpException {
        if (r.code != code) {
            throw refused(what, r);
        }
        return r;
    }

    private static FtpException refused(String what, Reply r) {
        return new FtpException(FtpException.Kind.REMOTE_REFUSED,
                "O servidor recusou " + what + " (" + r.code + "): " + r.text.split("\n")[0], r.code);
    }

    private static FtpException fail(FtpException.Kind kind, String msg, IOException cause) {
        FtpException e = new FtpException(kind, msg);
        e.initCause(cause);
        return e;
    }

    private IOException markBroken(IOException e) {
        if (e instanceof FtpException) {
            FtpException f = (FtpException) e;
            if (f.kind() == FtpException.Kind.REMOTE_REFUSED || f.kind() == FtpException.Kind.VERIFICATION_FAILED
                    || f.kind() == FtpException.Kind.RESUME_UNSUPPORTED) {
                return e; // a conexão de controle continua utilizável
            }
        }
        broken = true;
        return e;
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // nada a fazer
        }
    }
}
