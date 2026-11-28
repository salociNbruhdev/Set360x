package app.x360pocket.content;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** ContentSink em disco local (JVM/testes). Recusa caminhos fora da raiz. */
public final class DirectoryContentSink implements ContentSink {
    private final Path root;

    public DirectoryContentSink(Path root) { this.root = root.toAbsolutePath().normalize(); }

    private Path resolve(String rel) throws IOException {
        Path p = root.resolve(rel).normalize();
        if (!p.startsWith(root) || p.equals(root)) {
            throw new ContentException(ContentException.Kind.UNSAFE_NAME, "Caminho fora do destino: " + rel);
        }
        for (Path current = p; current.startsWith(root); current = current.getParent()) {
            if (Files.isSymbolicLink(current)) {
                throw new ContentException(ContentException.Kind.UNSAFE_NAME, "Link simbólico no destino: " + current);
            }
            if (current.equals(root)) break;
        }
        return p;
    }

    @Override public boolean exists(String rel) throws IOException { return Files.exists(resolve(rel)); }

    @Override public void ensureDirectory(String rel) throws IOException { Files.createDirectories(resolve(rel)); }

    @Override public OutputStream createFile(String rel) throws IOException {
        return Files.newOutputStream(resolve(rel), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    @Override public InputStream openFile(String rel) throws IOException { return Files.newInputStream(resolve(rel)); }

    @Override public void delete(String rel) throws IOException { Files.deleteIfExists(resolve(rel)); }
}
