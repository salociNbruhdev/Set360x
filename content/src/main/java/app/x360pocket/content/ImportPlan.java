package app.x360pocket.content;

import java.util.List;

/** Onde um pacote deve ir dentro de Content/0000000000000000 e com quanta certeza. */
public final class ImportPlan {
    public enum Confidence {
        /** Cabeçalho válido, tipo conhecido e consistente: destino determinado com segurança. */
        CONFIDENT,
        /** O destino não pode ser determinado com segurança: pedir confirmação ao usuário. */
        NEEDS_CONFIRMATION,
        /** Ainda não suportado (ex.: GOD precisa também da pasta .data). */
        UNSUPPORTED
    }

    public final Confidence confidence;
    /** TITLEID/TIPO/arquivo, ou null se indeterminado. */
    public final String destRelative;
    public final String titleIdHex;
    public final Category category;
    public final List<String> reasons;

    ImportPlan(Confidence c, String dest, String titleIdHex, Category category, List<String> reasons) {
        this.confidence = c;
        this.destRelative = dest;
        this.titleIdHex = titleIdHex;
        this.category = category;
        this.reasons = reasons;
    }
}
