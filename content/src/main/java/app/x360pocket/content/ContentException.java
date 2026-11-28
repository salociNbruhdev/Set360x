package app.x360pocket.content;

import java.io.IOException;

public final class ContentException extends IOException {
    private static final long serialVersionUID = 1L;

    public enum Kind { ROOT_NOT_FOUND, CANCELLED, DESTINATION_EXISTS, UNSAFE_NAME, VERIFICATION_FAILED }

    private final Kind kind;

    public ContentException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() { return kind; }
}
