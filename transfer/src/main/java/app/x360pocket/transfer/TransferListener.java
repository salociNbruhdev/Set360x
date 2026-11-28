package app.x360pocket.transfer;

/** Chamado na thread da fila: quem atualiza interface deve repassar para a thread principal. */
public interface TransferListener {
    void onJobChanged(JobSnapshot snapshot);

    TransferListener NONE = s -> { };
}
