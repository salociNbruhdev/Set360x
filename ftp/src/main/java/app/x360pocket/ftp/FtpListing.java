package app.x360pocket.ftp;

import java.util.List;

/** Resultado de uma listagem. Linhas que nenhum parser entendeu ficam em {@code unparsed}, nunca somem em silêncio. */
public final class FtpListing {
    private final List<FtpEntry> entries;
    private final List<String> unparsed;
    private final boolean viaMlsd;

    public FtpListing(List<FtpEntry> entries, List<String> unparsed, boolean viaMlsd) {
        this.entries = entries;
        this.unparsed = unparsed;
        this.viaMlsd = viaMlsd;
    }

    public List<FtpEntry> entries() { return entries; }
    public List<String> unparsed() { return unparsed; }
    public boolean viaMlsd() { return viaMlsd; }
}
