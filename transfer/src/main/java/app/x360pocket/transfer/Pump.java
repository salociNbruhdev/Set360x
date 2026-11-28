package app.x360pocket.transfer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

final class Pump {
    static final int CHUNK = 1 << 20;

    private Pump() { }

    static void copy(InputStream in, OutputStream out, long startDone, long total, TransferProgress p)
            throws IOException {
        byte[] buf = new byte[CHUNK];
        long done = startDone;
        int n;
        p.onBytes(done, total);
        while ((n = in.read(buf)) > 0) {
            if (p.isCancelled()) {
                throw new TransferException(TransferException.Kind.CANCELLED, "Transferência interrompida.");
            }
            out.write(buf, 0, n);
            done += n;
            p.onBytes(done, total);
        }
    }
}
