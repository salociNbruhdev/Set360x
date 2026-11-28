package app.x360pocket.conversion.xdvdfs;

import java.io.IOException;

/** Erro de leitura/extração com categoria estável, para a UI mostrar mensagens específicas. */
public final class XdvdfsException extends IOException {
    public enum Kind {
        /** Nenhuma assinatura XDVDFS encontrada nos layouts conhecidos. */
        NOT_XDVDFS,
        /** Metadados apontam para dados além do fim do arquivo. */
        TRUNCATED,
        /** Estrutura de diretório inválida (ponteiros, ciclos, nomes duplicados...). */
        INVALID_ENTRY,
        /** Nome que sairia do diretório de destino ou contém caracteres proibidos. */
        UNSAFE_PATH,
        /** Limite de segurança excedido (profundidade, entradas, tamanho de tabela). */
        LIMIT_EXCEEDED,
        DESTINATION_NOT_EMPTY,
        INSUFFICIENT_SPACE,
        CANCELLED,
        /** Releitura do resultado não bateu com o que foi gravado. */
        VERIFICATION_FAILED,
    }

    private static final long serialVersionUID = 1L;

    private final Kind kind;

    public XdvdfsException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
