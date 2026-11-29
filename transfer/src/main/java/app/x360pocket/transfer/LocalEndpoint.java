package app.x360pocket.transfer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/** Pasta do sistema de arquivos (java.nio). Usado nos testes da JVM e para armazenamento acessível por caminho. */
public final class LocalEndpoint implements Endpoint {
    private final Path root;
    private final String concurrencyRoot;

    public LocalEndpoint(Path root) {
        this.root = root.toAbsolutePath().normalize();
        String key;
        try {
            key = "local:" + this.root.toRealPath().toString().replace(java.io.File.separatorChar, '/')
                    .toLowerCase(java.util.Locale.ROOT);
        } catch (IOException e) {
            key = null;
        }
        concurrencyRoot = key;
    }

    @Override public String label() { return root.toString(); }
    @Override public String concurrencyRoot() { return concurrencyRoot; }
    public Path root() { return root; }

    private Path resolve(String rel) throws TransferException {
        PathUtil.validateRelative(rel);
        Path p = root.resolve(rel).normalize();
        if (!p.startsWith(root)) {
            throw new TransferException(TransferException.Kind.UNSAFE_NAME, "Caminho fora da raiz: " + rel);
        }
        for (Path current = p; current.startsWith(root); current = current.getParent()) {
            if (Files.isSymbolicLink(current)
                    || (Files.exists(current, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isRegularFile(current) && !Files.isDirectory(current))) {
                throw new TransferException(TransferException.Kind.UNSAFE_NAME, "Arquivo especial ou link simbólico: " + current);
            }
            if (current.equals(root)) break;
        }
        return p;
    }

    private static TransferException wrap(IOException e) {
        if (e instanceof TransferException) return (TransferException) e;
        if (e instanceof NoSuchFileException) {
            return new TransferException(TransferException.Kind.NOT_FOUND, "Não encontrado: " + e.getMessage(), e);
        }
        if (e instanceof FileAlreadyExistsException) {
            return new TransferException(TransferException.Kind.ALREADY_EXISTS, "Já existe: " + e.getMessage(), e);
        }
        return new TransferException(TransferException.Kind.PERMANENT, "Falha no armazenamento: " + e.getMessage(), e);
    }

    @Override
    public EntryInfo stat(String path) throws IOException {
        Path p = resolve(path);
        if (!Files.exists(p)) return null;
        try {
            return Files.isDirectory(p) ? new EntryInfo(p.getFileName() == null ? "" : p.getFileName().toString(), true, -1)
                    : new EntryInfo(p.getFileName().toString(), false, Files.size(p));
        } catch (IOException e) {
            throw wrap(e);
        }
    }

    @Override
    public List<EntryInfo> list(String dir) throws IOException {
        Path p = resolve(dir);
        List<EntryInfo> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(p)) {
            for (Path c : ds) {
                boolean d = Files.isDirectory(c, LinkOption.NOFOLLOW_LINKS);
                if (!d && !Files.isRegularFile(c, LinkOption.NOFOLLOW_LINKS)) {
                    throw new TransferException(TransferException.Kind.UNSAFE_NAME, "Arquivo especial ou link simbólico: " + c);
                }
                out.add(new EntryInfo(c.getFileName().toString(), d, d ? -1 : Files.size(c)));
            }
        } catch (IOException e) {
            throw wrap(e);
        }
        out.sort((a, b) -> a.name().compareTo(b.name()));
        return out;
    }

    @Override
    public void mkdirs(String dir) throws IOException {
        try {
            Files.createDirectories(resolve(dir));
        } catch (IOException e) {
            throw wrap(e);
        }
    }

    @Override
    public void delete(String path) throws IOException {
        try {
            Files.deleteIfExists(resolve(path));
        } catch (IOException e) {
            throw wrap(e);
        }
    }

    @Override
    public void rename(String from, String to) throws IOException {
        try {
            Files.move(resolve(from), resolve(to)); // sem REPLACE_EXISTING: nunca sobrescreve
        } catch (IOException e) {
            throw wrap(e);
        }
    }

    @Override public long usableSpace() throws IOException { return Files.getFileStore(root).getUsableSpace(); }

    @Override public boolean supportsResume() { return true; }

    @Override public boolean canPull() { return true; }

    @Override public boolean canPushStream() { return true; }

    @Override
    public InputStream openRead(String path, long offset) throws IOException {
        try {
            FileChannel ch = FileChannel.open(resolve(path), StandardOpenOption.READ);
            ch.position(offset);
            return Channels.newInputStream(ch);
        } catch (IOException e) {
            throw wrap(e);
        }
    }

    @Override
    public OutputStream openWrite(String path, long offset) throws IOException {
        Path p = resolve(path);
        try {
            if (offset == 0) {
                return Channels.newOutputStream(FileChannel.open(p, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE));
            }
            FileChannel ch = FileChannel.open(p, StandardOpenOption.WRITE);
            if (ch.size() < offset) {
                ch.close();
                throw new TransferException(TransferException.Kind.RESUME_UNSUPPORTED,
                        "O parcial tem menos bytes do que o ponto de retomada.");
            }
            ch.truncate(offset);
            ch.position(offset);
            return Channels.newOutputStream(ch);
        } catch (IOException e) {
            throw wrap(e);
        }
    }
}
