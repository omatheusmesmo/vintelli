package dev.omatheusmesmo.vintelli.tui.keymap;

import dev.omatheusmesmo.vintelli.tui.AcpAgentsToolWindow;
import dev.omatheusmesmo.vintelli.tui.ProblemsToolWindow;
import dev.omatheusmesmo.vintelli.tui.RunToolWindow;
import dev.omatheusmesmo.vintelli.tui.ShellThemes;
import dev.omatheusmesmo.vintelli.tui.TerminalToolWindow;
import dev.omatheusmesmo.vintelli.tui.ToolWindow;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.style.Modifier;
import dev.tamboui.terminal.Frame;
import dev.tamboui.tui.event.KeyEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntellijColumnRenderTest {

    private static final List<ToolWindow> WINDOWS = windowList();
    private static final Rect PALETTE_AREA = new Rect(0, 0, 80, 30);
    private static final String INTELLIJ_HINT = "(IntelliJ: ";

    private static List<ToolWindow> windowList() {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        return List.of(new RunToolWindow(() -> themes), new TerminalToolWindow(() -> themes),
                new ProblemsToolWindow(() -> themes), new AcpAgentsToolWindow(() -> themes));
    }

    @Test
    void paletteRowOfRunShowsNoIntellijChordWhileTheActiveChordMatchesIt() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        String row = paletteRow(keymap, "activate run", "Activate Run Tool Window");

        assertTrue(row.contains("Alt+4"), row);
        assertFalse(row.contains("IntelliJ"), "Run already answers to Alt+4, nothing extra to show: " + row);
    }

    @Test
    void paletteRowOfRunShowsTheIntellijChordWhileTheActiveChordDiffers(@TempDir Path directory) throws IOException {
        Path userFile = Files.writeString(directory.resolve("keymap.properties"), "ActivateRunToolWindow = F6\n");
        Keymap keymap = Keymap.load(KeymapProfile.DEFAULT, WINDOWS, userFile);

        String row = paletteRow(keymap, "activate run", "Activate Run Tool Window");

        assertTrue(row.contains("F6"), row);
        assertTrue(row.contains("(IntelliJ: Alt+4)"), "the palette shows the IntelliJ chord next to the active one: " + row);
    }

    @Test
    void paletteRowOfSearchEverywhereHidesTheDoubleShiftChordTerminalsCannotSend() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        String row = paletteRow(keymap, "search ev", "Search Everywhere");

        assertTrue(row.contains("Ctrl+p"), row);
        assertFalse(row.contains("Double Shift"), "a chord a terminal cannot send is not shown in the palette: " + row);
    }

    @Test
    void paletteRowOfAnUnboundActionShowsItsIntellijChord() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        String row = paletteRow(keymap, "open settings", "Open Settings");

        assertTrue(row.contains("(IntelliJ: Ctrl+Alt+S)"), row);
    }

    @Test
    void helpRowCutsTheIntellijColumnFirstAndKeepsTheNameAndTheActiveChord() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
        assertTrue(helpRow(keymap, new Rect(0, 0, 80, 130), "Search Everywhere").contains("(IntelliJ: "),
                "precondition: Search Everywhere shows an IntelliJ hint when there is room for it");

        String row = helpRow(keymap, new Rect(0, 0, 52, 130), "Search Everywhere");

        assertTrue(row.contains("Search Everywhere"), "the action name is never cut: " + row);
        assertTrue(row.contains(keymap.describeBindings(KeyActions.SEARCH_EVERYWHERE)),
                "the active chord is never cut: " + row);
        assertFalse(row.contains("IntelliJ"), "the IntelliJ column is the part that gives way: " + row);
    }

    @Test
    void helpRowAt80ColumnsShowsTheIntellijChordAndWhyATerminalCannotSendIt() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
        String row = helpRow(keymap, new Rect(0, 0, 80, 130), "Search Everywhere");

        assertTrue(row.contains("Double Shift"), row);
        assertTrue(row.contains("not sent by terminals"), row);
    }

    @Test
    void helpRowAt80ColumnsKeepsTheNameAndTheActiveChordOfEveryAction() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
        String rendered = render(new Rect(0, 0, 80, 150), (frame, area) -> {
            KeymapHelpOverlay overlay = new KeymapHelpOverlay(keymap);
            overlay.open();
            overlay.render(frame, area);
        });

        for (KeyAction action : keymap.actions()) {
            String row = rendered.lines().filter(line -> line.contains(action.label() + "  ")).findFirst()
                    .orElseThrow(() -> new AssertionError("no help row for " + action.label()));
            if (keymap.isBound(action.id())) {
                assertTrue(row.contains(keymap.describeBindings(action.id())), action.id() + " lost its chord: " + row);
            } else {
                assertTrue(row.contains("-"), action.id() + " shows no dash: " + row);
            }
            assertFalse(row.contains("(unbound)"), "an unbound row shows a dash, not the word: " + row);
        }
    }

    @Test
    void helpRowOfAnActionThatAlreadyAnswersToItsIntellijChordRepeatsNothing() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        assertFalse(helpRow(keymap, new Rect(0, 0, 80, 130), "Activate Run Tool Window").contains("IntelliJ"),
                "Run is bound to Alt+4 already, so the help does not repeat Alt+4");
        assertFalse(helpRow(keymap, new Rect(0, 0, 80, 130), "Activate Terminal Tool Window").contains("IntelliJ"),
                "Terminal is bound to Alt+F12 already, so the help does not repeat Alt+F12");
    }

    @Test
    void helpRowShowsTheIntellijChordWhileTheBoundChordDiffers(@TempDir Path directory) throws IOException {
        Path userFile = Files.writeString(directory.resolve("keymap.properties"), "ActivateRunToolWindow = F6\n");
        Keymap keymap = Keymap.load(KeymapProfile.DEFAULT, WINDOWS, userFile);

        String row = helpRow(keymap, new Rect(0, 0, 80, 130), "Activate Run Tool Window");

        assertTrue(row.contains("F6"), row);
        assertTrue(row.contains("(IntelliJ: Alt+4)"), "the help shows the IntelliJ chord next to the bound one: " + row);
    }

    @Test
    void helpRowOfAnUnboundActionShowsTheIntellijChordAndADash() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);

        String row = helpRow(keymap, new Rect(0, 0, 80, 130), "Open Settings");

        assertTrue(row.contains("(IntelliJ: Ctrl+Alt+S)"), row);
        assertTrue(row.contains("-"), row);
        assertFalse(row.contains("(unbound)"), row);
    }

    @Test
    void theIntellijHintOfTheHelpOverlayIsItalicAndNeverDim() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
        KeymapHelpOverlay overlay = new KeymapHelpOverlay(keymap);
        overlay.open();
        Rect area = new Rect(0, 0, 80, 130);

        Buffer buffer = renderBuffer(area, (frame, rect) -> overlay.render(frame, rect));

        assertIntellijHintsReadAsHints(buffer, area, true);
    }

    @Test
    void theIntellijHintOfThePaletteIsNeverDim() {
        Keymap keymap = Keymap.ofProfile(KeymapProfile.DEFAULT, WINDOWS);
        CommandPalette palette = new CommandPalette(keymap.actions(), keymap);
        palette.open();
        Rect tall = new Rect(0, 0, 80, 130);

        Buffer buffer = renderBuffer(tall, (frame, area) -> palette.render(frame, area));

        assertIntellijHintsReadAsHints(buffer, tall, false);
    }

    private static void assertIntellijHintsReadAsHints(Buffer buffer, Rect area, boolean everyHintIsItalic) {
        int hints = 0;
        int italicHints = 0;
        for (int y = 0; y < area.height(); y++) {
            String line = rowText(buffer, area, y);
            for (int x = line.indexOf(INTELLIJ_HINT); x >= 0; x = line.indexOf(INTELLIJ_HINT, x + 1)) {
                Set<Modifier> modifiers = buffer.get(x, y).style().addModifiers();
                if (modifiers.contains(Modifier.REVERSED)) {
                    continue;
                }
                hints++;
                assertFalse(modifiers.contains(Modifier.DIM), "an IntelliJ hint is dimmed: " + line);
                if (modifiers.contains(Modifier.ITALIC)) {
                    italicHints++;
                } else if (everyHintIsItalic) {
                    throw new AssertionError("an IntelliJ hint of the help overlay lost its italic: " + line);
                }
            }
        }
        assertTrue(hints > 0, "the rendered area shows an IntelliJ hint to check");
        assertTrue(italicHints > 0, "an unselected IntelliJ hint keeps its italic");
    }

    private static String rowText(Buffer buffer, Rect area, int y) {
        StringBuilder text = new StringBuilder();
        for (int x = 0; x < area.width(); x++) {
            text.append(buffer.get(x, y).symbol());
        }
        return text.toString();
    }

    private static Buffer renderBuffer(Rect area, BiConsumer<Frame, Rect> draw) {
        Buffer buffer = Buffer.empty(area);
        draw.accept(Frame.forTesting(buffer), area);
        return buffer;
    }

    private static String paletteRow(Keymap keymap, String filter, String label) {
        CommandPalette palette = new CommandPalette(keymap.actions(), keymap);
        palette.open();
        for (char character : filter.toCharArray()) {
            palette.handleKey(KeyEvent.ofChar(character));
        }
        String rendered = render(PALETTE_AREA, (frame, area) -> palette.render(frame, area));
        return rendered.lines().filter(line -> line.contains(label) && !line.contains("╭")).findFirst()
                .orElseThrow(() -> new AssertionError("no palette row for " + label + " in:\n" + rendered));
    }

    private static String helpRow(Keymap keymap, Rect area, String label) {
        KeymapHelpOverlay overlay = new KeymapHelpOverlay(keymap);
        overlay.open();
        String rendered = render(area, (frame, rect) -> overlay.render(frame, rect));
        return rendered.lines().filter(line -> line.contains(label)).findFirst()
                .orElseThrow(() -> new AssertionError("no help row for " + label + " in:\n" + rendered));
    }

    private static String render(Rect area, BiConsumer<Frame, Rect> draw) {
        Buffer buffer = Buffer.empty(area);
        draw.accept(Frame.forTesting(buffer), area);
        StringBuilder text = new StringBuilder();
        for (int y = 0; y < area.height(); y++) {
            for (int x = 0; x < area.width(); x++) {
                text.append(buffer.get(x, y).symbol());
            }
            text.append('\n');
        }
        return text.toString();
    }
}
