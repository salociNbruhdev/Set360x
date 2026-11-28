package app.x360pocket.conversion.god;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Buffer fixo de 0x1000 bytes com hashes SHA-1 de 20 bytes (até 204), resto zerado. */
final class HashList {
    static final int SIZE = 0x1000;
    static final int HASH = 20;
    static final int CAPACITY = SIZE / HASH; // 204

    final byte[] buffer = new byte[SIZE];
    private int count;

    void add(byte[] hash20) {
        if (count >= CAPACITY || hash20.length != HASH) {
            throw new IllegalStateException("lista de hashes cheia ou hash inválido");
        }
        System.arraycopy(hash20, 0, buffer, count * HASH, HASH);
        count++;
    }

    int count() { return count; }

    byte[] digest() {
        return sha1(buffer, 0, SIZE);
    }

    static byte[] sha1(byte[] data, int off, int len) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            md.update(data, off, len);
            return md.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
