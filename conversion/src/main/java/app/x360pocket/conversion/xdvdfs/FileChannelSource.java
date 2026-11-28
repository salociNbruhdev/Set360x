package app.x360pocket.conversion.xdvdfs;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Leitura posicional sobre um FileChannel (arquivo local ou descritor obtido via SAF no Android). */
public final class FileChannelSource implements RandomAccessSource {
    private final FileChannel channel;

    public FileChannelSource(FileChannel channel) {
        this.channel = channel;
    }

    public static FileChannelSource open(Path path) throws IOException {
        return new FileChannelSource(FileChannel.open(path, StandardOpenOption.READ));
    }

    @Override
    public long length() throws IOException {
        return channel.size();
    }

    @Override
    public void readFully(long offset, byte[] dst, int dstOff, int len) throws IOException {
        ByteBuffer buf = ByteBuffer.wrap(dst, dstOff, len);
        long pos = offset;
        while (buf.hasRemaining()) {
            int n = channel.read(buf, pos);
            if (n < 0) {
                throw new EOFException("Fim do arquivo em " + pos);
            }
            pos += n;
        }
    }

    @Override
    public void close() throws IOException {
        channel.close();
    }
}
