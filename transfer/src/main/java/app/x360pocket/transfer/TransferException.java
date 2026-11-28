package app.x360pocket.transfer;

import java.io.IOException;

/** Erro de transferência com categoria estável: a fila decide retentar, falhar ou limpar conforme o tipo. */
public final class TransferException extends IOException {
    private static final long serialVersionUID = 1L;

    public enum Kind {
        /** Cancelamento ou pausa pedidos pelo usuário. */
        CANCELLED,
        /** Falha de rede/dispositivo em que reconectar e retomar faz sentido. */
        TRANSIENT,
        /** Falha que repetir não resolve (disco cheio, permissão, credenciais...). */
        PERMANENT,
        ALREADY_EXISTS,
        NOT_FOUND,
        RESUME_UNSUPPORTED,
        VERIFICATION_FAILED,
        /** Combinação de origem/destino que a fila ainda não sabe executar. */
        UNSUPPORTED,
        UNSAFE_NAME,
    }

    private final Kind kind;

    public TransferException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public TransferException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() { return kind; }

    public boolean isRetryable() { return kind == Kind.TRANSIENT; }
}
