package app.x360pocket.conversion.xdvdfs;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** Destino em disco local (JVM/testes). A raiz é criada sob demanda e removida no rollback se vazia. */
public final class DirectorySink implements ExtractionSink {
    private final Path root;
    private boolean rootCreated;

    public DirectorySink(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    @Override
    public boolean isEmpty() throws IOException {
        if (!Files.exists(root)) {
            return true;
        }
        if (!Files.isDirectory(root)) {
            throw new IOException("O destino existe e não é uma pasta: " + root);
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(root)) {
            return !ds.iterator().hasNext();
        }
    }

    private void ensureRoot() throws IOException {
        if (!Files.exists(root)) {
            Files.createDirectories(root);
            rootCreated = true;
        }
    }

    private Path resolveSafe(String relative) throws IOException {
        Path p = root.resolve(relative).normalize();
        if (!p.startsWith(root) || p.equals(root)) {
            throw new XdvdfsException(XdvdfsException.Kind.UNSAFE_PATH,
                    "Caminho fora do destino autorizado: " + relative);
        }
        return p;
    }

    @Override
    public void createDirectory(String relativePath) throws IOException {
        ensureRoot();
        Files.createDirectory(resolveSafe(relativePath));
    }

    @Override
    public OutputStream createFile(String relativePath) throws IOException {
        ensureRoot();
        return Files.newOutputStream(resolveSafe(relativePath), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    @Override
    public InputStream openFile(String relativePath) throws IOException {
        return Files.newInputStream(resolveSafe(relativePath));
    }

    @Override
    public void rollback(List<String> createdPaths) throws IOException {
        IOException first = null;
        for (int i = createdPaths.size() - 1; i >= 0; i--) {
            try {
                Files.deleteIfExists(resolveSafe(createdPaths.get(i)));
            } catch (IOException e) {
                if (first == null) {
                    first = e;
                }
            }
        }
        if (rootCreated) {
            try {
                Files.deleteIfExists(root);
            } catch (IOException e) {
                if (first == null) {
                    first = e;
                }
            }
        }
        if (first != null) {
            throw first;
        }
    }
}
