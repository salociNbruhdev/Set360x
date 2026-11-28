package app.x360pocket.ftp;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Servidor FTP mínimo em memória, em loopback, só para testes. Implementa o que o cliente usa
 * (USER/PASS/TYPE/PWD/CWD/PASV/LIST/MLSD/MKD/RMD/DELE/RNFR/RNTO/SIZE/REST/STOR/RETR/QUIT) e permite
 * injetar falhas. Reflete o MEU entendimento do protocolo: não substitui teste em console real.
 */
public final class FakeFtpServer implements Closeable {
    final ServerSocket server;
    final Map<String, byte[]> files = new ConcurrentHashMap<>();
    final Set<String> dirs = ConcurrentHashMap.newKeySet();
    final List<String> log = new CopyOnWriteArrayList<>();
    volatile String user = "xbox";
    volatile String pass = "xbox";
    volatile boolean mlsd = true;
    volatile boolean size = true;
    volatile boolean rest = true;
    volatile boolean pasv = true;
    volatile boolean silent = false;
    volatile boolean dosList = false;
    /** Faz o SIZE mentir (soma N bytes), para testar a verificação. */
    volatile long sizeLie = 0;
    /** RETR envia N bytes a menos mas responde 226 normalmente. */
    volatile long shortDownloadBy = 0;
    /** One-shot: derruba a conexão depois de enviar N bytes no RETR. */
    volatile long dropDownloadAfter = -1;
    /** One-shot: derruba a conexão depois de receber N bytes no STOR (mantendo o parcial). */
    volatile long dropUploadAfter = -1;

    public FakeFtpServer() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        dirs.add("/");
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try {
                    Socket c = server.accept();
                    Thread s = new Thread(() -> session(c));
                    s.setDaemon(true);
                    s.start();
                } catch (IOException e) {
                    return;
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    public int port() { return server.getLocalPort(); }

    public void addDirectory(String path) { dirs.add(path); }

    public byte[] fileBytes(String path) { return files.get(path); }

    FtpConfig config() {
        return new FtpConfig("127.0.0.1", port(), "xbox", "xbox", 2000, 2000, "", StandardCharsets.UTF_8);
    }

    @Override
    public void close() throws IOException {
        server.close();
    }

    // ---------------- sessão ----------------

    private void session(Socket c) {
        ServerSocket pasvSock = null;
        try {
            c.setSoTimeout(30000);
            BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
            OutputStream out = c.getOutputStream();
            if (silent) {
                while (in.readLine() != null) { /* nunca responde */ }
                return;
            }
            reply(out, "220 FakeFTP pronto");
            String cwd = "/";
            boolean authed = false;
            String pendingUser = null;
            long restOffset = 0;
            String renameFrom = null;
            String line;
            while ((line = in.readLine()) != null) {
                String cmd = line.contains(" ") ? line.substring(0, line.indexOf(' ')).toUpperCase() : line.toUpperCase();
                String arg = line.contains(" ") ? line.substring(line.indexOf(' ') + 1) : "";
                log.add(cmd.equals("PASS") ? "PASS ****" : line);
                switch (cmd) {
                    case "USER":
                        pendingUser = arg;
                        reply(out, "331 Senha necessária");
                        break;
                    case "PASS":
                        if (user.equals(pendingUser) && pass.equals(arg)) {
                            authed = true;
                            reply(out, "230 Logado");
                        } else {
                            reply(out, "530 Login incorreto");
                        }
                        break;
                    case "QUIT":
                        reply(out, "221 Tchau");
                        return;
                    default:
                        if (!authed) {
                            reply(out, "530 Faça login primeiro");
                            break;
                        }
                        switch (cmd) {
                            case "TYPE": reply(out, "200 Tipo alterado"); break;
                            case "NOOP": reply(out, "200 ok"); break;
                            case "PWD": reply(out, "257 \"" + cwd + "\" é o diretório atual"); break;
                            case "CWD": {
                                String p = resolve(cwd, arg);
                                if (dirs.contains(p)) { cwd = p; reply(out, "250 ok"); } else reply(out, "550 Pasta inexistente");
                                break;
                            }
                            case "MKD": {
                                String p = resolve(cwd, arg);
                                if (dirs.contains(p) || files.containsKey(p)) reply(out, "550 Já existe");
                                else { dirs.add(p); reply(out, "257 \"" + p + "\" criada"); }
                                break;
                            }
                            case "RMD": {
                                String p = resolve(cwd, arg);
                                if (dirs.remove(p)) reply(out, "250 removida"); else reply(out, "550 Falha");
                                break;
                            }
                            case "DELE": {
                                String p = resolve(cwd, arg);
                                if (files.remove(p) != null) reply(out, "250 removido"); else reply(out, "550 Arquivo inexistente");
                                break;
                            }
                            case "RNFR": {
                                String p = resolve(cwd, arg);
                                if (files.containsKey(p) || dirs.contains(p)) { renameFrom = p; reply(out, "350 Informe o destino"); }
                                else reply(out, "550 Origem inexistente");
                                break;
                            }
                            case "RNTO": {
                                String to = resolve(cwd, arg);
                                if (renameFrom != null && files.containsKey(renameFrom)) files.put(to, files.remove(renameFrom));
                                else if (renameFrom != null && dirs.remove(renameFrom)) dirs.add(to);
                                renameFrom = null;
                                reply(out, "250 renomeado");
                                break;
                            }
                            case "SIZE": {
                                if (!size) { reply(out, "502 SIZE não implementado"); break; }
                                byte[] d = files.get(resolve(cwd, arg));
                                if (d == null) reply(out, "550 Arquivo inexistente"); else reply(out, "213 " + (d.length + sizeLie));
                                break;
                            }
                            case "REST":
                                if (!rest) { reply(out, "502 REST não implementado"); break; }
                                restOffset = Long.parseLong(arg.trim());
                                reply(out, "350 Reiniciando em " + restOffset);
                                break;
                            case "PASV":
                                if (!pasv) { reply(out, "502 PASV não implementado"); break; }
                                if (pasvSock != null) pasvSock.close();
                                pasvSock = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
                                int pp = pasvSock.getLocalPort();
                                reply(out, "227 Modo passivo (127,0,0,1," + (pp / 256) + "," + (pp % 256) + ")");
                                break;
                            case "LIST":
                            case "MLSD": {
                                if (cmd.equals("MLSD") && !mlsd) { reply(out, "500 MLSD desconhecido"); break; }
                                String p = arg.isEmpty() ? cwd : resolve(cwd, arg);
                                if (!dirs.contains(p)) { reply(out, "550 Pasta inexistente"); break; }
                                if (pasvSock == null) { reply(out, "425 Use PASV primeiro"); break; }
                                reply(out, "150 Listagem");
                                try (Socket d = pasvSock.accept()) {
                                    d.getOutputStream().write(listing(p, cmd.equals("MLSD")).getBytes(StandardCharsets.UTF_8));
                                }
                                pasvSock.close(); pasvSock = null;
                                reply(out, "226 Concluído");
                                break;
                            }
                            case "RETR": {
                                String p = resolve(cwd, arg);
                                byte[] data = files.get(p);
                                long off = restOffset; restOffset = 0;
                                if (data == null) { reply(out, "550 Arquivo inexistente"); break; }
                                if (pasvSock == null) { reply(out, "425 Use PASV primeiro"); break; }
                                reply(out, "150 Enviando");
                                Socket d = pasvSock.accept();
                                pasvSock.close(); pasvSock = null;
                                OutputStream dout = d.getOutputStream();
                                long limit = dropDownloadAfter;
                                int pos = (int) off;
                                boolean dropped = false;
                                int end = data.length - (int) shortDownloadBy;
                                while (pos < end) {
                                    int n = Math.min(32768, end - pos);
                                    if (limit >= 0 && pos - off + n > limit) {
                                        n = (int) (limit - (pos - off));
                                        dropped = true;
                                    }
                                    dout.write(data, pos, n);
                                    pos += n;
                                    if (dropped) break;
                                }
                                dout.flush();
                                if (dropped) {
                                    dropDownloadAfter = -1;
                                    d.close();
                                    c.close();
                                    return;
                                }
                                d.close();
                                reply(out, "226 Concluído");
                                break;
                            }
                            case "STOR": {
                                String p = resolve(cwd, arg);
                                long off = restOffset; restOffset = 0;
                                if (pasvSock == null) { reply(out, "425 Use PASV primeiro"); break; }
                                byte[] existing = files.get(p);
                                ByteArrayOutputStream acc = new ByteArrayOutputStream();
                                if (off > 0) {
                                    if (existing == null || existing.length < off) { reply(out, "554 Offset inválido"); break; }
                                    acc.write(existing, 0, (int) off);
                                }
                                reply(out, "150 Recebendo");
                                Socket d = pasvSock.accept();
                                pasvSock.close(); pasvSock = null;
                                long limit = dropUploadAfter;
                                InputStream din = d.getInputStream();
                                byte[] buf = new byte[32768];
                                long got = 0;
                                int n;
                                boolean dropped = false;
                                while ((n = din.read(buf)) > 0) {
                                    if (limit >= 0 && got + n >= limit) {
                                        int keep = (int) (limit - got);
                                        acc.write(buf, 0, keep);
                                        dropped = true;
                                        break;
                                    }
                                    acc.write(buf, 0, n);
                                    got += n;
                                }
                                files.put(p, acc.toByteArray());
                                if (dropped) {
                                    dropUploadAfter = -1;
                                    d.close();
                                    c.close();
                                    return;
                                }
                                d.close();
                                reply(out, "226 Concluído");
                                break;
                            }
                            default:
                                reply(out, "502 Comando não implementado: " + cmd);
                        }
                }
            }
        } catch (IOException ignored) {
            // cliente encerrou ou falha simulada
        } finally {
            try { if (pasvSock != null) pasvSock.close(); } catch (IOException ignored) { }
            try { c.close(); } catch (IOException ignored) { }
        }
    }

    private static void reply(OutputStream out, String s) throws IOException {
        out.write((s + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static String resolve(String cwd, String arg) {
        String raw = arg.startsWith("/") ? arg : (cwd.equals("/") ? "/" : cwd + "/") + arg;
        List<String> parts = new ArrayList<>();
        for (String s : raw.split("/")) {
            if (s.isEmpty() || s.equals(".")) continue;
            if (s.equals("..")) { if (!parts.isEmpty()) parts.remove(parts.size() - 1); } else parts.add(s);
        }
        return "/" + String.join("/", parts);
    }

    private String listing(String dir, boolean mlsdFormat) {
        StringBuilder sb = new StringBuilder();
        String prefix = dir.equals("/") ? "/" : dir + "/";
        List<String> names = new ArrayList<>();
        for (String d : dirs) if (!d.equals(dir) && d.startsWith(prefix) && d.indexOf('/', prefix.length()) < 0) names.add(d);
        for (String f : files.keySet()) if (f.startsWith(prefix) && f.indexOf('/', prefix.length()) < 0) names.add(f);
        names.sort(String::compareTo);
        if (mlsdFormat) {
            sb.append("type=cdir;modify=20260101120000; ").append(dir).append("\r\n");
            sb.append("type=pdir;modify=20260101120000; ..\r\n");
        } else if (!dosList) {
            sb.append("total 0\r\n");
            sb.append("drwxr-xr-x 2 ftp ftp 0 Jan 01 12:00 .\r\n");
            sb.append("drwxr-xr-x 2 ftp ftp 0 Jan 01 12:00 ..\r\n");
        }
        for (String full : names) {
            String name = full.substring(prefix.length());
            boolean isDir = dirs.contains(full);
            long len = isDir ? 0 : files.get(full).length;
            if (mlsdFormat) {
                sb.append("type=").append(isDir ? "dir" : "file").append(";size=").append(len)
                        .append(";modify=20260101120000; ").append(name).append("\r\n");
            } else if (dosList) {
                sb.append("01-01-26  12:00PM  ").append(isDir ? "<DIR>" : String.valueOf(len)).append(" ").append(name).append("\r\n");
            } else {
                sb.append(isDir ? "drwxr-xr-x 2 ftp ftp 0" : "-rw-r--r-- 1 ftp ftp " + len)
                        .append(" Jan 01 12:00 ").append(name).append("\r\n");
            }
        }
        return sb.toString();
    }

    static byte[] bytes(long seed, int len) {
        byte[] b = new byte[len];
        new java.util.Random(seed).nextBytes(b);
        return b;
    }

    @Override
    public String toString() {
        return "FakeFtpServer@" + port() + Arrays.asList(files.keySet().size());
    }
}
