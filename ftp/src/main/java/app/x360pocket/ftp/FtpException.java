package app.x360pocket.ftp;

import java.io.IOException;

/** Erro de FTP com categoria estável para a UI diagnosticar rede, credenciais e servidor. */
public final class FtpException extends IOException {
    private static final long serialVersionUID = 1L;

    public enum Kind {
        /** Host inexistente, porta fechada ou rede inacessível. */
        CONNECTION_FAILED,
        /** Servidor não respondeu no tempo configurado. */
        TIMEOUT,
        /** A conexão caiu no meio de uma operação. */
        CONNECTION_LOST,
        AUTH_FAILED,
        /** Resposta que não segue o protocolo esperado. */
        PROTOCOL_ERROR,
        /** O servidor recusou o comando (4xx/5xx). */
        REMOTE_REFUSED,
        RESUME_UNSUPPORTED,
        CANCELLED,
        VERIFICATION_FAILED,
        /** Destino já existe e a política é não sobrescrever. */
        ALREADY_EXISTS,
    }

    private final Kind kind;
    private final int replyCode;

    public FtpException(Kind kind, String message) {
        this(kind, message, 0);
    }

    public FtpException(Kind kind, String message, int replyCode) {
        super(message);
        this.kind = kind;
        this.replyCode = replyCode;
    }

    public Kind kind() { return kind; }

    /** Código de resposta FTP quando aplicável (0 se não houver). */
    public int replyCode() { return replyCode; }

    /** Falhas de rede em que reconectar e retomar faz sentido. */
    public boolean isRetryable() {
        return kind == Kind.CONNECTION_LOST || kind == Kind.TIMEOUT || kind == Kind.CONNECTION_FAILED;
    }
}
