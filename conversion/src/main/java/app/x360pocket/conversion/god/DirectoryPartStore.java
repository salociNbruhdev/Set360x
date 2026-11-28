package app.x360pocket.conversion.god;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** PartStore em disco local (JVM/testes). A pasta é criada sob demanda. */
public final class DirectoryPartStore implements PartStore {
    private final Path dir;
    private boolean dirCreated;

    public DirectoryPartStore(Path dir) {
        this.dir = dir.toAbsolutePath().normalize();
    }

    @Override
    public PositionalOutput createPart(int index) throws IOException {
        if (!Files.exists(dir)) {
            Files.createDirectories(dir);
            dirCreated = true;
        }
        FileChannel ch = FileChannel.open(dir.resolve(PartStore.partName(index)),
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        return new PositionalOutput() {
            @Override
            public void writeAt(long position, byte[] b, int off, int len) throws IOException {
                ByteBuffer buf = ByteBuffer.wrap(b, off, len);
                long pos = position;
                while (buf.hasRemaining()) {
                    pos += ch.write(buf, pos);
                }
            }

            @Override
            public void close() throws IOException {
                ch.close();
            }
        };
    }

    @Override
    public InputStream openPart(int index) throws IOException {
        return Files.newInputStream(dir.resolve(PartStore.partName(index)));
    }

    @Override
    public void deleteParts(int count) throws IOException {
        for (int i = 0; i < count; i++) {
            Files.deleteIfExists(dir.resolve(PartStore.partName(i)));
        }
        if (dirCreated) {
            Files.deleteIfExists(dir);
        }
    }
}
