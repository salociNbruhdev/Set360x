package app.x360pocket.content;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** TreeNode sobre java.nio (JVM/testes). */
public final class FileTreeNode implements TreeNode {
    private final Path path;

    public FileTreeNode(Path path) { this.path = path; }

    public Path path() { return path; }

    @Override public String name() { return path.getFileName() == null ? path.toString() : path.getFileName().toString(); }

    @Override public boolean isDirectory() { return Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS); }

    @Override public long length() {
        try { return Files.isDirectory(path) ? -1 : Files.size(path); } catch (IOException e) { return -1; }
    }

    @Override public String revision() {
        try {
            var attributes = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            return path.toAbsolutePath().normalize() + "\n" + attributes.fileKey() + "\n"
                    + attributes.size() + "\n" + attributes.lastModifiedTime();
        } catch (IOException e) {
            return null;
        }
    }

    @Override public List<TreeNode> children() throws IOException {
        List<TreeNode> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(path)) {
            for (Path p : ds) {
                if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)
                        || Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    out.add(new FileTreeNode(p));
                }
            }
        }
        out.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        return out;
    }

    @Override public InputStream open() throws IOException { return Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS); }
}
