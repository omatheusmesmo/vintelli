package dev.omatheusmesmo.vintelli.api.acp;

/**
 * Raised when an agent does not advertise a stored-session operation, such as listing or loading
 * sessions. The TUI tells it apart from a transport failure to show the reason instead of an error.
 */
public final class UnsupportedAcpSessionException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    public UnsupportedAcpSessionException(String message) {
        super(message);
    }
}
