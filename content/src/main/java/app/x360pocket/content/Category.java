package app.x360pocket.content;

/** Abas da página do jogo. MARKETPLACE reúne todo o conteúdo que não é jogo, DLC nem atualização. */
public enum Category {
    GAME("Jogos"),
    DLC("DLCs"),
    UPDATE("Atualizações"),
    MARKETPLACE("Marketplace");

    private final String label;

    Category(String label) { this.label = label; }

    public String label() { return label; }
}
