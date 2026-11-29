package app.x360pocket.transfer;

import app.x360pocket.ftp.FtpClient;
import app.x360pocket.ftp.FtpConfig;
import app.x360pocket.ftp.FtpException;
import java.io.IOException;

/** Testa a autenticação e a permissão de listar a pasta sem gravar no servidor. */
public final class FtpDiagnostic {
    private FtpDiagnostic() {}

    public static String test(FtpConfig cfg, String root) throws IOException {
        try (FtpClient client = new FtpClient(cfg)) {
            try {
                client.connect();
            } catch (FtpException e) {
                return switch (e.kind()) {
                    case AUTH_FAILED -> "Credenciais · " + e.getMessage();
                    case CONNECTION_FAILED, TIMEOUT -> "Endereço, porta ou rede · " + e.getMessage();
                    default -> "Servidor FTP · " + e.getMessage();
                };
            }
            String path = root == null || root.isBlank() ? "/" : root;
            try {
                var listing = client.list(path);
                return "Conexão e leitura verificadas em " + path + " · " + listing.entries().size() + " item(ns).";
            } catch (FtpException e) {
                if (e.kind() == FtpException.Kind.REMOTE_REFUSED)
                    return "Acesso à pasta · Confira o caminho e a permissão de leitura. " + e.getMessage();
                return "Listagem FTP · " + e.getMessage();
            }
        }
    }
}
