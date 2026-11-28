package app.x360pocket.content;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/** Árvore de arquivos abstrata: pasta local na JVM ou pasta do SAF no Android. */
public interface TreeNode {
    String name();

    boolean isDirectory();

    /** Tamanho em bytes (arquivos); -1 se desconhecido. */
    long length();

    List<TreeNode> children() throws IOException;

    InputStream open() throws IOException;
}
