package app.x360pocket.conversion.god;

import java.io.IOException;
import java.io.InputStream;

/** Onde os arquivos Data0000, Data0001... são criados/lidos. Deve recusar sobrescrita. */
public interface PartStore {
    /** Cria o arquivo da parte (falha se existir). */
    PositionalOutput createPart(int index) throws IOException;

    InputStream openPart(int index) throws IOException;

    /** Remove as partes 0..count-1 (melhor esforço), usado em cancelamento ou falha. */
    void deleteParts(int count) throws IOException;

    static String partName(int index) {
        return String.format("Data%04d", index);
    }
}
