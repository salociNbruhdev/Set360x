package app.x360pocket.transfer;

/** Executa os testes da fila (arquivos locais) e do adaptador FTP. Usado pelo Gradle (:transfer:selfTest). */
public final class AllTransferTests {
    private AllTransferTests() { }

    public static void main(String[] args) throws Exception {
        int fails = TransferSelfTest.runAll();
        fails += app.x360pocket.ftp.FtpEndpointSelfTest.runAll();
        if (fails > 0) System.exit(1);
    }
}
