package dev.omatheusmesmo.vintelli.tui.terminal;

import java.io.IOException;
import java.util.ArrayDeque;

import dev.tamboui.backend.jline3.JLineBackend;
import org.jline.terminal.Terminal;
import org.jline.terminal.Terminal.MouseTracking;
import org.jline.terminal.impl.AbstractWindowsTerminal;

/**
 * {@link JLineBackend} that drives JLine's {@link Terminal#trackMouse(MouseTracking)}
 * alongside the DECSET SGR escape sequences, normalizes JLine's Windows mouse button
 * codes, and rewrites SGR underline colors to the colon form terminals read. On Windows,
 * JLine's {@code AbstractWindowsTerminal} drops console mouse input records unless
 * {@code trackMouse} enables {@code ENABLE_MOUSE_INPUT} on the input handle, and its
 * {@code buttonBitToCode} swaps Win32 {@code RIGHTMOST_BUTTON_PRESSED} (bit 2) and
 * {@code FROM_LEFT_2ND_BUTTON_PRESSED} (bit 4) to SGR codes 1 (middle) and 2 (right).
 */
public final class TrackingJLineBackend extends JLineBackend {

    private static final int ESC = 27;
    private static final int PEEK_TIMEOUT_MS = 50;
    private static final int MAX_SGR_PARAM_LENGTH = 32;
    private static final int SGR_WHEEL_BIT = 64;
    private static final int SGR_BUTTON_MASK = 3;
    private static final int SGR_MIDDLE_BUTTON = 1;
    private static final int SGR_RIGHT_BUTTON = 2;

    private final boolean normalizeWindowsMouseButtons;
    private final ArrayDeque<Integer> pendingInput = new ArrayDeque<>();

    public TrackingJLineBackend() throws IOException {
        super();
        this.normalizeWindowsMouseButtons = jlineTerminal() instanceof AbstractWindowsTerminal<?>;
    }

    public TrackingJLineBackend(Terminal terminal) {
        super(terminal);
        this.normalizeWindowsMouseButtons = terminal instanceof AbstractWindowsTerminal<?>;
    }

    @Override
    public int read(int timeout) throws IOException {
        if (!normalizeWindowsMouseButtons) {
            return super.read(timeout);
        }
        if (!pendingInput.isEmpty()) {
            return pendingInput.removeFirst();
        }
        int codePoint = super.read(timeout);
        if (codePoint == ESC) {
            bufferEscapeSequence();
            return pendingInput.removeFirst();
        }
        return codePoint;
    }

    @Override
    public int peek(int timeout) throws IOException {
        if (!normalizeWindowsMouseButtons) {
            return super.peek(timeout);
        }
        if (!pendingInput.isEmpty()) {
            return pendingInput.peekFirst();
        }
        int codePoint = super.read(timeout);
        if (codePoint < 0) {
            return codePoint;
        }
        if (codePoint == ESC) {
            bufferEscapeSequence();
            return pendingInput.peekFirst();
        }
        pendingInput.addLast(codePoint);
        return codePoint;
    }

    private void bufferEscapeSequence() throws IOException {
        int next = super.peek(PEEK_TIMEOUT_MS);
        if (next != '[') {
            pendingInput.addLast(ESC);
            return;
        }
        super.read(PEEK_TIMEOUT_MS);
        int afterBracket = super.peek(PEEK_TIMEOUT_MS);
        if (afterBracket != '<') {
            pendingInput.addLast(ESC);
            pendingInput.addLast((int) '[');
            return;
        }
        super.read(PEEK_TIMEOUT_MS);
        StringBuilder params = new StringBuilder();
        int terminator = -1;
        while (params.length() < MAX_SGR_PARAM_LENGTH) {
            int ch = super.read(PEEK_TIMEOUT_MS);
            if (ch == 'M' || ch == 'm') {
                terminator = ch;
                break;
            }
            if ((ch < '0' || ch > '9') && ch != ';') {
                appendPending(ESC, '[', '<');
                appendPending(params);
                if (ch >= 0) {
                    pendingInput.addLast(ch);
                }
                return;
            }
            params.append((char) ch);
        }
        if (terminator < 0) {
            appendPending(ESC, '[', '<');
            appendPending(params);
            return;
        }
        appendPending(ESC, '[', '<');
        appendPending(rewriteWindowsSgrMouseParams(params.toString()));
        pendingInput.addLast(terminator);
    }

    private void appendPending(int... codePoints) {
        for (int codePoint : codePoints) {
            pendingInput.addLast(codePoint);
        }
    }

    private void appendPending(CharSequence text) {
        for (int index = 0; index < text.length(); index++) {
            pendingInput.addLast((int) text.charAt(index));
        }
    }

    static String rewriteWindowsSgrMouseParams(String params) {
        int firstSep = params.indexOf(';');
        if (firstSep <= 0) {
            return params;
        }
        int cb;
        try {
            cb = Integer.parseInt(params.substring(0, firstSep));
        } catch (NumberFormatException ignored) {
            return params;
        }
        if (cb < 0 || (cb & SGR_WHEEL_BIT) != 0) {
            return params;
        }
        int button = cb & SGR_BUTTON_MASK;
        if (button != SGR_MIDDLE_BUTTON && button != SGR_RIGHT_BUTTON) {
            return params;
        }
        int swapped = (cb & ~SGR_BUTTON_MASK) | (button == SGR_MIDDLE_BUTTON ? SGR_RIGHT_BUTTON : SGR_MIDDLE_BUTTON);
        return swapped + params.substring(firstSep);
    }

    @Override
    public void writeRaw(String data) {
        super.writeRaw(SgrCompatibility.forTerminals(data));
    }

    @Override
    public void enableMouseCapture(boolean motion) throws IOException {
        super.enableMouseCapture(motion);
        jlineTerminal().trackMouse(motion ? MouseTracking.Any : MouseTracking.Button);
    }

    @Override
    public void disableMouseCapture() throws IOException {
        try {
            jlineTerminal().trackMouse(MouseTracking.Off);
        } finally {
            super.disableMouseCapture();
        }
    }
}

