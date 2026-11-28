package app.x360pocket.conversion.xdvdfs;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * Monta imagens XDVDFS SINTÉTICAS (somente para testes). Segue o formato como entendido na
 * implementação do leitor: descritor no setor 32, tabelas de diretório como árvore binária com a
 * raiz no deslocamento 0, entradas alinhadas a 4 bytes, preenchimento 0xFF, tudo little-endian.
 * Limitação: leitor e construtor compartilham a mesma interpretação do formato; compatibilidade com
 * imagens reais ainda precisa ser validada com material autorizado.
 */
public final class XdvdfsImageBuilder {
    static final int SECTOR = 2048;

    static final class Node {
        final String name;
        final boolean dir;
        final byte[] data;
        boolean emptyMarker;
        final List<Node> children = new ArrayList<>();
        long sector;
        long tableSize;

        Node(String name, boolean dir, byte[] data) {
            this.name = name;
            this.dir = dir;
            this.data = data;
        }

        Node file(String fileName, byte[] bytes) {
            children.add(new Node(fileName, false, bytes));
            return this;
        }

        Node dir(String dirName) {
            Node n = new Node(dirName, true, null);
            children.add(n);
            return n;
        }

        /** Diretório vazio no estilo "tabela de 1 setor preenchida com 0xFF". */
        Node emptyMarkerDir(String dirName) {
            Node n = dir(dirName);
            n.emptyMarker = true;
            return this;
        }
    }

    private static final class Table {
        final List<Node> preorder = new ArrayList<>();
        final List<Integer> offsets = new ArrayList<>();
        final List<Integer> left = new ArrayList<>();
        final List<Integer> right = new ArrayList<>();
        int size;
    }

    static Node root() {
        return new Node("", true, null);
    }

    public static byte[] singleFile(String name, byte[] contents) {
        return build(root().file(name, contents));
    }

    static byte[] build(Node root) {
        // 1) setores das tabelas (BFS), a partir do setor 33
        long next = 33;
        List<Node> dirs = new ArrayList<>();
        Deque<Node> queue = new ArrayDeque<>();
        queue.add(root);
        while (!queue.isEmpty()) {
            Node d = queue.poll();
            dirs.add(d);
            for (Node c : d.children) {
                if (c.dir) {
                    queue.add(c);
                }
            }
        }
        List<Table> tables = new ArrayList<>();
        for (Node d : dirs) {
            Table t = layoutTable(d.children);
            tables.add(t);
            if (d.children.isEmpty() && !d.emptyMarker) {
                d.sector = 0;
                d.tableSize = 0;
            } else if (d.children.isEmpty()) {
                d.sector = next;
                d.tableSize = SECTOR;
                next += 1;
            } else {
                d.sector = next;
                d.tableSize = t.size;
                next += t.size / SECTOR;
            }
        }
        // 2) setores dos arquivos
        for (Node d : dirs) {
            for (Node c : d.children) {
                if (!c.dir) {
                    if (c.data.length == 0) {
                        c.sector = 0;
                    } else {
                        c.sector = next;
                        next += (c.data.length + SECTOR - 1) / SECTOR;
                    }
                }
            }
        }
        byte[] img = new byte[(int) (next * SECTOR)];
        // 3) descritor de volume
        int d0 = 32 * SECTOR;
        byte[] magic = "MICROSOFT*XBOX*MEDIA".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(magic, 0, img, d0, magic.length);
        put32(img, d0 + 0x14, root.sector);
        put32(img, d0 + 0x18, root.tableSize);
        for (int i = 0; i < 8; i++) {
            img[d0 + 0x1C + i] = (byte) (0xA0 + i);
        }
        System.arraycopy(magic, 0, img, d0 + 0x7EC, magic.length);
        // 4) tabelas e dados
        for (int i = 0; i < dirs.size(); i++) {
            Node d = dirs.get(i);
            Table t = tables.get(i);
            if (d.children.isEmpty()) {
                if (d.emptyMarker) {
                    java.util.Arrays.fill(img, (int) (d.sector * SECTOR), (int) (d.sector * SECTOR) + SECTOR, (byte) 0xFF);
                }
                continue;
            }
            int base = (int) (d.sector * SECTOR);
            java.util.Arrays.fill(img, base, base + t.size, (byte) 0xFF);
            for (int k = 0; k < t.preorder.size(); k++) {
                Node c = t.preorder.get(k);
                int o = base + t.offsets.get(k);
                put16(img, o, t.left.get(k));
                put16(img, o + 2, t.right.get(k));
                put32(img, o + 4, c.sector);
                put32(img, o + 8, c.dir ? c.tableSize : c.data.length);
                img[o + 12] = (byte) (c.dir ? 0x10 : 0x20);
                byte[] nm = c.name.getBytes(StandardCharsets.ISO_8859_1);
                img[o + 13] = (byte) nm.length;
                System.arraycopy(nm, 0, img, o + 14, nm.length);
                // bytes de padding de alinhamento ficam como 0xFF
            }
            for (Node c : d.children) {
                if (!c.dir && c.data.length > 0) {
                    System.arraycopy(c.data, 0, img, (int) (c.sector * SECTOR), c.data.length);
                }
            }
        }
        return img;
    }

    private static Table layoutTable(List<Node> children) {
        Table t = new Table();
        if (children.isEmpty()) {
            return t;
        }
        List<Node> sorted = new ArrayList<>(children);
        Collections.sort(sorted, Comparator
                .comparing((Node n) -> n.name.toLowerCase(Locale.ROOT)).thenComparing(n -> n.name));
        int[] l = new int[sorted.size()];
        int[] r = new int[sorted.size()];
        java.util.Arrays.fill(l, -1);
        java.util.Arrays.fill(r, -1);
        int rootIdx = bst(sorted, 0, sorted.size() - 1, l, r);
        List<Integer> order = new ArrayList<>();
        preorder(rootIdx, l, r, order);
        int cursor = 0;
        int[] offsetOf = new int[sorted.size()];
        for (int idx : order) {
            int entrySize = align4(14 + sorted.get(idx).name.getBytes(StandardCharsets.ISO_8859_1).length);
            if (cursor % SECTOR + entrySize > SECTOR) {
                cursor = ((cursor + SECTOR - 1) / SECTOR) * SECTOR;
            }
            offsetOf[idx] = cursor;
            cursor += entrySize;
        }
        for (int idx : order) {
            t.preorder.add(sorted.get(idx));
            t.offsets.add(offsetOf[idx]);
            t.left.add(l[idx] < 0 ? 0 : offsetOf[l[idx]] / 4);
            t.right.add(r[idx] < 0 ? 0 : offsetOf[r[idx]] / 4);
        }
        t.size = ((cursor + SECTOR - 1) / SECTOR) * SECTOR;
        return t;
    }

    private static int bst(List<Node> s, int lo, int hi, int[] l, int[] r) {
        if (lo > hi) {
            return -1;
        }
        int mid = (lo + hi) >>> 1;
        l[mid] = bst(s, lo, mid - 1, l, r);
        r[mid] = bst(s, mid + 1, hi, l, r);
        return mid;
    }

    private static void preorder(int idx, int[] l, int[] r, List<Integer> out) {
        if (idx < 0) {
            return;
        }
        out.add(idx);
        preorder(l[idx], l, r, out);
        preorder(r[idx], l, r, out);
    }

    private static int align4(int v) {
        return (v + 3) & ~3;
    }

    static void put16(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >>> 8);
    }

    static void put32(byte[] b, int o, long v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >>> 8);
        b[o + 2] = (byte) (v >>> 16);
        b[o + 3] = (byte) (v >>> 24);
    }
}
