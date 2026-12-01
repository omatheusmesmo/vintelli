package dev.omatheusmesmo.vintelli.tui.terminal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

import dev.tamboui.terminal.BackendProvider;
import dev.tamboui.tui.event.Event;
import dev.tamboui.tui.event.EventParser;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.tui.event.MouseEventKind;
import org.jline.terminal.Size;
import org.jline.terminal.Terminal.MouseTracking;
import org.jline.terminal.impl.AbstractWindowsTerminal;
import org.jline.terminal.impl.DumbTerminal;
import org.jline.terminal.spi.SystemStream;
import org.junit.jupiter.api.Test;

class TrackingJLineBackendTest {

    @Test
    void drivesJLineMouseTrackingTransitionsAndResetsOnClose() throws Exception {
        RecordingTerminal terminal = new RecordingTerminal();
        try (terminal) {
            try (TrackingJLineBackend backend = new TrackingJLineBackend(terminal)) {
                backend.enableMouseCapture(false);
                backend.enableMouseCapture(true);
                backend.disableMouseCapture();
            }
            assertEquals(List.of(MouseTracking.Button, MouseTracking.Any, MouseTracking.Off),
                    terminal.transitions());

            terminal.clearTransitions();
            try (TrackingJLineBackend backend = new TrackingJLineBackend(terminal)) {
                backend.enableMouseCapture(true);
            }
            assertEquals(List.of(MouseTracking.Any, MouseTracking.Off), terminal.transitions());
        }
    }

    @Test
    void rewritesUnderlineColorsToColonFormInWriteRaw() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (DumbTerminal terminal = new DumbTerminal(InputStream.nullInputStream(), output);
                TrackingJLineBackend backend = new TrackingJLineBackend(terminal)) {
            backend.writeRaw("\u001b[4;58;2;1;2;3m");
            backend.flush();
        }
        String written = output.toString(StandardCharsets.UTF_8);
        assertTrue(written.contains("\u001b[4;58:2::1:2:3m"), written);
    }

    @Test
    void serviceLoaderDiscoversVintelliJLine3Provider() {
        List<BackendProvider> matched = ServiceLoader.load(BackendProvider.class).stream()
                .map(ServiceLoader.Provider::get)
                .filter(provider -> TrackingJLineBackendProvider.NAME.equals(provider.name()))
                .toList();
        assertEquals(1, matched.size());
        assertInstanceOf(TrackingJLineBackendProvider.class, matched.getFirst());
    }

    @Test
    void restoresWindowsMiddleAndRightButtonsFromJLineMouseEvents() throws Exception {
        try (FakeWindowsTerminal terminal = new FakeWindowsTerminal();
                TrackingJLineBackend backend = new TrackingJLineBackend(terminal)) {
            backend.enableMouseCapture(true);

            terminal.feedMouseEvent(0, 4, 12, 1);
            terminal.feedMouseEvent(0, 0, 12, 1);
            assertEquals(MouseEvent.press(MouseButton.MIDDLE, 12, 1), EventParser.readEvent(backend, 50));
            assertEquals(MouseEvent.release(MouseButton.MIDDLE, 12, 1), EventParser.readEvent(backend, 50));

            terminal.feedMouseEvent(0, 2, 14, 3);
            terminal.feedMouseEvent(0, 0, 14, 3);
            assertEquals(MouseEvent.press(MouseButton.RIGHT, 14, 3), EventParser.readEvent(backend, 50));
            assertEquals(MouseEvent.release(MouseButton.RIGHT, 14, 3), EventParser.readEvent(backend, 50));

            terminal.feedMouseEvent(0, 1, 8, 2);
            terminal.feedMouseEvent(0, 0, 8, 2);
            assertEquals(MouseEvent.press(MouseButton.LEFT, 8, 2), EventParser.readEvent(backend, 50));
            assertEquals(MouseEvent.release(MouseButton.LEFT, 8, 2), EventParser.readEvent(backend, 50));

            terminal.feedMouseEvent(4, -120 << 16, 8, 2);
            terminal.feedMouseEvent(4, 120 << 16, 8, 2);
            assertEquals(MouseEvent.scrollDown(8, 2), EventParser.readEvent(backend, 50));
            assertEquals(MouseEvent.scrollUp(8, 2), EventParser.readEvent(backend, 50));
        }
    }

    @Test
    void keepsEscapeAndCsiKeysIntactOnWindowsTerminal() throws Exception {
        try (FakeWindowsTerminal terminal = new FakeWindowsTerminal();
                TrackingJLineBackend backend = new TrackingJLineBackend(terminal)) {
            terminal.feedChars("\u001b\u001b[A");
            Event first = EventParser.readEvent(backend, 50);
            assertInstanceOf(KeyEvent.class, first);
            assertEquals(KeyCode.ESCAPE, ((KeyEvent) first).code());
            Event second = EventParser.readEvent(backend, 50);
            assertInstanceOf(KeyEvent.class, second);
            assertEquals(KeyCode.UP, ((KeyEvent) second).code());
        }
    }

    @Test
    void peekDoesNotConsumeOrDuplicateInputOnWindowsTerminal() throws Exception {
        try (FakeWindowsTerminal terminal = new FakeWindowsTerminal();
                TrackingJLineBackend backend = new TrackingJLineBackend(terminal)) {
            backend.enableMouseCapture(true);
            terminal.feedChars("a");
            assertEquals('a', backend.peek(50));
            assertEquals('a', backend.peek(50));
            assertEquals('a', backend.read(50));
            assertEquals(-2, backend.peek(10));

            terminal.feedMouseEvent(0, 4, 12, 1);
            assertEquals(27, backend.peek(50));
            assertEquals(27, backend.peek(50));
            assertEquals(27, backend.read(50));
            assertEquals('[', backend.peek(50));
            assertEquals('[', backend.peek(50));
            assertEquals('[', backend.read(50));
            assertEquals('<', backend.read(50));
            assertEquals('1', backend.read(50));
        }
    }

    @Test
    void leavesStandardSgrMouseButtonsUntouchedOnNonWindowsTerminals() throws Exception {
        byte[] sgr = "\u001b[<1;13;2M\u001b[<2;13;2M".getBytes(StandardCharsets.UTF_8);
        try (DumbTerminal terminal = new DumbTerminal(new ByteArrayInputStream(sgr), new ByteArrayOutputStream());
                TrackingJLineBackend backend = new TrackingJLineBackend(terminal)) {
            assertEquals(MouseEvent.press(MouseButton.MIDDLE, 12, 1), EventParser.readEvent(backend, 50));
            assertEquals(MouseEvent.press(MouseButton.RIGHT, 12, 1), EventParser.readEvent(backend, 50));
        }
    }

    @Test
    void rewritePreservesWheelAndModifiersWhileSwappingMiddleAndRight() {
        assertEquals("0;10;5", TrackingJLineBackend.rewriteWindowsSgrMouseParams("0;10;5"));
        assertEquals("1;10;5", TrackingJLineBackend.rewriteWindowsSgrMouseParams("2;10;5"));
        assertEquals("2;10;5", TrackingJLineBackend.rewriteWindowsSgrMouseParams("1;10;5"));
        assertEquals("33;10;5", TrackingJLineBackend.rewriteWindowsSgrMouseParams("34;10;5"));
        assertEquals("65;10;5", TrackingJLineBackend.rewriteWindowsSgrMouseParams("65;10;5"));
    }

    private static final class FakeWindowsTerminal extends AbstractWindowsTerminal<Void> {

        FakeWindowsTerminal() throws IOException {
            super(null, SystemStream.Output, new StringWriter(), "windows-test", TYPE_WINDOWS_VTP,
                    StandardCharsets.UTF_8, false, SignalHandler.SIG_IGN, null, 0, null, 0);
        }

        void feedMouseEvent(int type, int button, int x, int y) throws IOException {
            processMouseEvent(type, button, x, y);
            slaveInputPipe.flush();
        }

        void feedChars(String text) throws IOException {
            slaveInputPipe.write(text);
            slaveInputPipe.flush();
        }

        @Override
        public Size getSize() {
            return new Size(80, 24);
        }

        @Override
        public int getDefaultForegroundColor() {
            return -1;
        }

        @Override
        public int getDefaultBackgroundColor() {
            return -1;
        }

        @Override
        protected int getConsoleMode(Void console) {
            return 0;
        }

        @Override
        protected void setConsoleMode(Void console, int mode) {
        }

        @Override
        protected boolean processConsoleInput() {
            return false;
        }
    }

    private static final class RecordingTerminal extends DumbTerminal {

        private final List<MouseTracking> transitions = new ArrayList<>();

        RecordingTerminal() throws IOException {
            super(InputStream.nullInputStream(), new ByteArrayOutputStream());
        }

        @Override
        public boolean trackMouse(MouseTracking tracking) {
            transitions.add(tracking);
            return true;
        }

        List<MouseTracking> transitions() {
            return List.copyOf(transitions);
        }

        void clearTransitions() {
            transitions.clear();
        }
    }
}

