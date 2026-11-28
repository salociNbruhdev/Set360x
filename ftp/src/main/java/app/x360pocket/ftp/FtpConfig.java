package app.x360pocket.ftp;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/** Perfil de conexão. A senha nunca é registrada em logs. Só modo passivo é suportado. */
public final class FtpConfig {
    public final String host;
    public final int port;
    public final String user;
    public final String password;
    public final int connectTimeoutMs;
    public final int readTimeoutMs;
    public final String initialDirectory;
    public final Charset charset;

    public FtpConfig(String host, int port, String user, String password,
                     int connectTimeoutMs, int readTimeoutMs, String initialDirectory, Charset charset) {
        this.host = host;
        this.port = port;
        this.user = user;
        this.password = password;
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
        this.initialDirectory = initialDirectory == null ? "" : initialDirectory;
        this.charset = charset == null ? StandardCharsets.UTF_8 : charset;
    }

    public FtpConfig(String host, int port, String user, String password) {
        this(host, port, user, password, 8000, 15000, "", StandardCharsets.UTF_8);
    }

    @Override
    public String toString() {
        return "FtpConfig{" + user + "@" + host + ":" + port + "}"; // sem senha
    }
}
