package app.x360pocket.content;

/**
 * Tipos de conteúdo (campo em 0x344 do cabeçalho STFS). A categoria vem do VALOR LIDO NO PACOTE;
 * o nome da pasta só é usado para conferência. Valores além de 0x2, 0x7000 e 0xB0000 seguem a lista
 * comum da comunidade (free60) e não foram todos validados com pacotes reais.
 */
public enum ContentKind {
    SAVED_GAME(0x00000001, "Salvamento de jogo", Category.MARKETPLACE),
    MARKETPLACE_CONTENT(0x00000002, "DLC / conteúdo do Marketplace", Category.DLC),
    PUBLISHER(0x00000003, "Conteúdo de publicador", Category.MARKETPLACE),
    XBOX360_TITLE(0x00001000, "Título Xbox 360", Category.GAME),
    INSTALLED_GAME(0x00004000, "Jogo instalado", Category.GAME),
    XBOX_ORIGINAL_GAME(0x00005000, "Jogo do Xbox original", Category.GAME),
    GAMES_ON_DEMAND(0x00007000, "Games on Demand", Category.GAME),
    AVATAR_ITEM(0x00009000, "Item de avatar", Category.MARKETPLACE),
    PROFILE(0x00010000, "Perfil", Category.MARKETPLACE),
    GAMER_PICTURE(0x00020000, "Imagem de jogador", Category.MARKETPLACE),
    THEME(0x00030000, "Tema", Category.MARKETPLACE),
    CACHE_FILE(0x00040000, "Arquivo de cache", Category.MARKETPLACE),
    STORAGE_DOWNLOAD(0x00050000, "Download de armazenamento", Category.MARKETPLACE),
    GAME_DEMO(0x00080000, "Demo de jogo", Category.MARKETPLACE),
    VIDEO(0x00090000, "Vídeo", Category.MARKETPLACE),
    TITLE_UPDATE(0x000B0000, "Atualização de título (Title Update)", Category.UPDATE),
    GAME_TRAILER(0x000C0000, "Trailer de jogo", Category.MARKETPLACE),
    ARCADE_TITLE(0x000D0000, "Jogo Arcade", Category.GAME);

    private final int code;
    private final String label;
    private final Category category;

    ContentKind(int code, String label, Category category) {
        this.code = code;
        this.label = label;
        this.category = category;
    }

    public int code() { return code; }
    public String label() { return label; }
    public Category category() { return category; }

    /** null se o código não for conhecido. */
    public static ContentKind of(int code) {
        for (ContentKind k : values()) {
            if (k.code == code) return k;
        }
        return null;
    }

    public static String labelFor(int code) {
        ContentKind k = of(code);
        return k != null ? k.label : String.format("Tipo desconhecido (0x%08X)", code);
    }

    public static Category categoryFor(int code) {
        ContentKind k = of(code);
        return k != null ? k.category : Category.MARKETPLACE;
    }
}
