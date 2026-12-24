package dev.omatheusmesmo.vintelli.tui.editor;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.DocumentSymbol;
import dev.omatheusmesmo.vintelli.api.capability.ProviderHealth;
import dev.omatheusmesmo.vintelli.tui.ShellThemes;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Color;
import dev.tamboui.style.Modifier;
import dev.tamboui.terminal.Frame;
import dev.tamboui.toolkit.element.DefaultRenderContext;
import dev.tamboui.tui.event.MouseButton;
import dev.tamboui.tui.event.MouseEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorStickyLinesTest {

    private static final List<String> LINES = List.of(
            "public class Outer {",
            "    private int count;",
            "",
            "    /**",
            "     * Counts one more tick.",
            "     */",
            "    @Override",
            "    public void tick() {",
            "        int first = count;",
            "        int second = first + 1;",
            "        int third = second * 2;",
            "        int fourth = third - 3;",
            "        int fifth = fourth + second;",
            "        int sixth = fifth % 7;",
            "        int seventh = sixth + first;",
            "        int eighth = seventh * 3;",
            "        int ninth = eighth - sixth;",
            "        int tenth = ninth + third;",
            "        int eleventh = tenth / 2;",
            "        count = eleventh;",
            "    }",
            "}");
    private static final String SOURCE = String.join("\n", LINES) + "\n";
    private static final int CLASS_ROW = 0;
    private static final int TICK_ROW = 7;
    private static final int CARET_ROW = 19;
    private static final int PINNED_ROWS = 2;
    private static final Rect AREA = new Rect(0, 0, 60, 12);
    private static final List<DocumentSymbol> SYMBOLS = List.of(new DocumentSymbol("Outer", 5, 0, 0, 21, 1, 0, 13,
            0, 18, List.of(new DocumentSymbol("tick()", 6, 3, 4, 20, 5, TICK_ROW, 16, TICK_ROW, 20, List.of()))));

    @TempDir Path project;
    private final ShellThemes themes = new ShellThemes("dark", (Path) null);
    private final BlockingQueue<Runnable> deliveries = new LinkedBlockingQueue<>();
    private final Symbols provider = new Symbols();
    private final AtomicLong clock = new AtomicLong();

    @Test
    void theHeadersOfTheEnclosingClassAndMethodStayAboveTheViewportInTheMiddleOfTheMethod() throws Exception {
        BuiltinEditor editor = open();
        settle(editor);

        editor.document().goTo(CARET_ROW, 0);
        Buffer buffer = render(editor);

        int top = editor.document().scrollRow();
        assertTrue(top > TICK_ROW, "the viewport starts inside the method");
        assertTrue(rowText(buffer, 0).contains(LINES.get(CLASS_ROW)), "the class header is pinned on the first row");
        assertTrue(rowText(buffer, 1).contains(LINES.get(TICK_ROW)), "the method signature is pinned on the second row");
        assertTrue(rowText(buffer, 2).contains(LINES.get(top).strip()), "the body starts under the pinned rows");
        int gutter = Integer.toString(editor.document().lineCount()).length() + 4;
        assertEquals(Integer.toString(TICK_ROW + 1), rowText(buffer, 1).substring(0, gutter - 2).strip(),
                "the pinned method row shows its own line number");
        assertEquals(role("editor-sticky-line"), buffer.get(AREA.x() + 30, 0).style().bg().orElse(null),
                "the pinned rows carry the sticky background of the theme");
        assertTrue(buffer.get(AREA.x() + 30, 1).style().addModifiers().contains(Modifier.UNDERLINED),
                "the last pinned row is underlined as the bottom edge");
    }

    @Test
    void aClickOnTheFirstBodyRowUnderThePinnedRowsPlacesTheCaretOnThatRow() throws Exception {
        BuiltinEditor editor = open();
        settle(editor);
        editor.document().goTo(CARET_ROW, 0);
        Buffer before = render(editor);
        int top = editor.document().scrollRow();
        assertTrue(rowText(before, 0).contains(LINES.get(CLASS_ROW)), "the class header is pinned before the click");

        editor.handlePointer(MouseEvent.press(MouseButton.LEFT, AREA.x() + 10, AREA.y() + PINNED_ROWS));

        assertEquals(top, editor.document().row(), "the first body row under the pinned rows is the top row");
    }

    @Test
    void aClickOnAPinnedMethodHeaderJumpsToTheHeader() throws Exception {
        BuiltinEditor editor = open();
        settle(editor);
        editor.document().goTo(CARET_ROW, 0);
        render(editor);

        editor.handlePointer(MouseEvent.press(MouseButton.LEFT, AREA.x() + 10, AREA.y() + 1));
        Buffer after = render(editor);

        assertEquals(TICK_ROW, editor.document().row(), "the caret moves to the method signature");
        assertEquals(TICK_ROW, editor.document().scrollRow(), "the method signature becomes the top row");
        assertTrue(rowText(after, AREA.y() + 1).contains(LINES.get(TICK_ROW)),
                "the signature is the first body row, and it is no longer pinned");
    }

    @Test
    void nothingIsPinnedWhileTheHeaderOfTheScopeIsVisible() throws Exception {
        BuiltinEditor editor = open();
        settle(editor);

        Buffer buffer = render(editor);

        int gutter = Integer.toString(editor.document().lineCount()).length() + 4;
        assertEquals(0, editor.document().scrollRow(), "the viewport starts at the first line");
        assertEquals("1", rowText(buffer, AREA.y()).substring(0, gutter - 2).strip(), "the first row is the class line");
        assertEquals("2", rowText(buffer, AREA.y() + 1).substring(0, gutter - 2).strip(),
                "the second row is the first field, so nothing is pinned above it");
    }

    @Test
    void aStickyLinesSettingOfZeroLeavesTheBodyAtTheScrollRow() throws Exception {
        BuiltinEditor editor = open();
        editor.stickyLines(0);
        editor.document().goTo(CARET_ROW, 0);
        render(editor);

        int top = editor.document().scrollRow();
        Buffer buffer = render(editor);

        assertTrue(rowText(buffer, 0).contains(LINES.get(top)), "the first row is the scroll row, nothing is pinned");
        assertFalse(anyRowContains(buffer, LINES.get(CLASS_ROW)), "the class header is not pinned at zero");
        assertTrue(deliveries.isEmpty(), "no symbols are requested while the setting is zero");
    }

    @Test
    void symbolsThatArriveAfterTheCaretMovedKeepTheCaretVisible() throws Exception {
        BuiltinEditor editor = open();
        render(editor);
        editor.document().goTo(CARET_ROW, 0);
        render(editor);

        deliverNext();
        Buffer buffer = render(editor);

        int top = editor.document().scrollRow();
        int bodyRows = AREA.height() - 1 - PINNED_ROWS;
        assertTrue(top <= CARET_ROW && CARET_ROW < top + bodyRows,
                "the caret row is inside the body that remains under the pinned rows");
        assertTrue(anyRowContains(buffer, LINES.get(CARET_ROW)), "the caret line is drawn");
    }

    @Test
    void aFailedRequestKeepsThePinnedHeadersOfTheSameFileAndRetriesAfterTheBackoff() throws Exception {
        BuiltinEditor editor = open();
        settle(editor);
        editor.document().goTo(CARET_ROW, 0);
        render(editor);

        provider.fail();
        editor.document().replaceText(SOURCE + " ");
        render(editor);
        deliverNext();
        Buffer buffer = render(editor);

        assertTrue(rowText(buffer, AREA.y()).contains(LINES.get(CLASS_ROW)),
                "the headers of the same file stay pinned after a failed request");
        assertEquals(2, provider.requests(), "the failed request was made once");

        render(editor);
        assertTrue(deliveries.isEmpty(), "an unchanged text does not ask again during the backoff");
        assertEquals(2, provider.requests());

        clock.addAndGet(StickyScopeController.RETRY_BACKOFF.toNanos() + 1);
        render(editor);
        deliverNext();
        assertEquals(3, provider.requests(), "the request is retried once the backoff has passed");
    }

    @Test
    void theWheelScrollsTheBodyWhenThePointerIsOverAPinnedRow() throws Exception {
        BuiltinEditor editor = open();
        settle(editor);
        editor.document().goTo(CARET_ROW, 0);
        render(editor);
        int top = editor.document().scrollRow();

        editor.handlePointer(MouseEvent.scrollUp(AREA.x() + 10, AREA.y()));

        assertTrue(editor.document().scrollRow() < top, "the wheel over a pinned row scrolls the body up");
    }

    private BuiltinEditor open() throws IOException {
        Path file = project.toRealPath().resolve("Outer.java");
        Files.writeString(file, SOURCE);
        BuiltinEditor editor = new BuiltinEditor(project, null, themes::editorPalette);
        editor.attachStickyScopes(new StickyScopeController(() -> provider, editor, deliveries::add, Duration.ZERO,
                clock::get));
        editor.open(new OpenRequest(file, 0));
        return editor;
    }

    private Buffer settle(BuiltinEditor editor) throws InterruptedException {
        render(editor);
        deliverNext();
        return render(editor);
    }

    private void deliverNext() throws InterruptedException {
        Runnable delivery = deliveries.poll(5, TimeUnit.SECONDS);
        assertNotNull(delivery, "a request reached the render thread");
        delivery.run();
    }

    private Buffer render(BuiltinEditor editor) {
        Buffer buffer = Buffer.empty(AREA);
        editor.element().render(Frame.forTesting(buffer), AREA, context());
        return buffer;
    }

    private DefaultRenderContext context() {
        DefaultRenderContext context = DefaultRenderContext.createEmpty();
        context.setStyleEngine(themes.engine());
        return context;
    }

    private Color role(String role) {
        Color background = EditorElement.roleStyle(context(), role).bg().orElse(null);
        assertNotNull(background, "the theme defines the " + role + " role with a background");
        return background;
    }

    private static boolean anyRowContains(Buffer buffer, String text) {
        for (int y = AREA.y(); y < AREA.bottom(); y++) {
            if (rowText(buffer, y).contains(text)) {
                return true;
            }
        }
        return false;
    }

    private static String rowText(Buffer buffer, int y) {
        StringBuilder text = new StringBuilder();
        for (int x = AREA.x(); x < AREA.right(); x++) {
            text.append(buffer.get(x, y).symbol());
        }
        return text.toString();
    }

    private static final class Symbols implements NavigationCapability {

        private final AtomicInteger requests = new AtomicInteger();
        private volatile boolean failing;

        void fail() {
            failing = true;
        }

        int requests() {
            return requests.get();
        }

        @Override
        public CapabilityResult<List<Location>> definition(SourcePosition position) {
            return CapabilityResult.ok(List.of());
        }

        @Override
        public CapabilityResult<List<Location>> references(SourcePosition position, boolean includeDeclaration) {
            return CapabilityResult.ok(List.of());
        }

        @Override
        public CapabilityResult<List<DocumentSymbol>> documentSymbols(Path file) {
            requests.incrementAndGet();
            if (failing) {
                return CapabilityResult.failed(new CapabilityFailure("failed", "server is down"));
            }
            return CapabilityResult.ok(SYMBOLS);
        }

        @Override
        public CapabilityResult<List<WorkspaceSymbol>> workspaceSymbols(String query) {
            return CapabilityResult.ok(List.of());
        }

        @Override
        public String identifier() {
            return "fixture-navigation";
        }

        @Override
        public String provenance() {
            return "fixture language server";
        }

        @Override
        public ProviderHealth health() {
            return ProviderHealth.available();
        }
    }
}
