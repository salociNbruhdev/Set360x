package app.x360pocket.content;

import java.util.ArrayList;
import java.util.List;

public final class ImportPlanner {
    private ImportPlanner() { }

    /** @param header cabeçalho lido do próprio arquivo (null se não for pacote STFS legível) */
    public static ImportPlan plan(String fileName, StfsHeader header) {
        return plan(fileName, header, false);
    }

    public static ImportPlan plan(String fileName, StfsHeader header, boolean allowGodSet) {
        List<String> why = new ArrayList<>();
        if (header == null) {
            why.add("O arquivo não é um pacote STFS legível; o Title ID e o tipo não puderam ser determinados.");
            return new ImportPlan(ImportPlan.Confidence.NEEDS_CONFIRMATION, null, null, null, why);
        }
        ContentKind kind = ContentKind.of(header.contentType);
        if (kind == ContentKind.GAMES_ON_DEMAND && !allowGodSet) {
            why.add("Games on Demand precisa do arquivo de cabeçalho e da pasta .data juntos; a importação de GOD ainda não é suportada.");
            return new ImportPlan(ImportPlan.Confidence.UNSUPPORTED, null, header.titleIdHex(), Category.GAME, why);
        }
        if (header.titleId == 0) {
            why.add("O pacote traz Title ID 00000000.");
        }
        if (kind == null) {
            why.add("Tipo de conteúdo não catalogado: 0x" + header.contentTypeHex() + ".");
        }
        if (header.hashStatus == StfsHeader.HashStatus.MISMATCH) {
            why.add("O SHA-1 do cabeçalho não confere (pacote possivelmente corrompido ou modificado).");
        }
        try {
            ContentCopier.validate(fileName);
            if (fileName.contains("/")) throw new ContentException(ContentException.Kind.UNSAFE_NAME, fileName);
        } catch (ContentException e) {
            why.add("Nome de arquivo inseguro: " + fileName);
        }
        if (!why.isEmpty()) {
            return new ImportPlan(ImportPlan.Confidence.NEEDS_CONFIRMATION, null, header.titleIdHex(), header.category(), why);
        }
        return new ImportPlan(ImportPlan.Confidence.CONFIDENT,
                header.titleIdHex() + "/" + header.contentTypeHex() + "/" + fileName,
                header.titleIdHex(), header.category(), why);
    }
}
