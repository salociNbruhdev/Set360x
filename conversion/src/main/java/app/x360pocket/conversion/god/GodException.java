package app.x360pocket.conversion.god;

import java.io.IOException;

public final class GodException extends IOException {
    private static final long serialVersionUID = 1L;

    public enum Kind { INVALID_ARGUMENT, CANCELLED, VERIFICATION_FAILED }

    private final Kind kind;

    public GodException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() { return kind; }
}
