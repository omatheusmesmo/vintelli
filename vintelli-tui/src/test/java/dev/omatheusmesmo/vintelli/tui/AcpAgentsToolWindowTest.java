package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.IntStream;

import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.PermissionChoice;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.PermissionRequest;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.Update;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge.OpenRequest;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.omatheusmesmo.vintelli.tui.icons.IconMode;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.layout.Size;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.KeyModifiers;
import dev.tamboui.style.Style;
import dev.tamboui.tui.pilot.Pilot;
import dev.tamboui.toolkit.app.ToolkitTestRunner;
import org.junit.jupiter.api.Test;

class AcpAgentsToolWindowTest {

    @Test
    void webSurfaceCannotStartAnAgentSession() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        FakeChat chat = new FakeChat();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, new UiWorkQueue());
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));

        shell.handle(KeyEvent.ofKey(KeyCode.ENTER), ActionSurface.WEB);

        assertFalse(chat.opened.await(100, TimeUnit.MILLISECONDS), "web input must not spawn a configured agent");
    }

    @Test
    void pilotStreamsMarkdownAndDiffAndWaitsForThePermissionChoice() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        FakeChat chat = new FakeChat();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            assertEquals("tool-acp.agents", test.runner().focusManager().focusedId());
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));

            pilot.press("change the source");
            var area = pilot.findElement("tool-acp.agents");
            pilot.click(area.x() + area.width() - 5, findRow(rendered.get(), "[Enter] Send"));

            assertTrue(chat.permission.await(5, TimeUnit.SECONDS));
            assertFalse(chat.promptCompleted.await(100, TimeUnit.MILLISECONDS),
                    "the synchronous ACP permission handler must keep the prompt turn blocked");
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Permission required"));
            var permissionArea = pilot.findElement("tool-acp.agents");
            int headerRow = findRow(rendered.get(), "Permission required:");
            pilot.click(permissionArea.x() + 4, headerRow);
            assertFalse(chat.promptCompleted.await(100, TimeUnit.MILLISECONDS),
                    "clicking the permission heading must not choose an option");
            String visible = screen(rendered);
            assertTrue(visible.contains("Hello agent"), visible);
            assertTrue(visible.contains("streamed"), visible);
            assertTrue(visible.contains("- old line"), visible);
            assertTrue(visible.contains("+ new line"), visible);
            assertDiffStyle(rendered.get(), "- old line", themes.resolver("editor-diff-removed").toStyle());
            assertDiffStyle(rendered.get(), "+ new line", themes.resolver("editor-diff-added").toStyle());

            pilot.press(KeyCode.ENTER);
            assertTrue(chat.promptCompleted.await(5, TimeUnit.SECONDS));
            assertEquals("allow-once", chat.choice.get().optionId());
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Permission choice:")
                    && screen(rendered).contains("allow-once"));
        }
    }

    @Test
    void croppedPermissionChoicesKeepTheirExactMouseMapping() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        FakeChat chat = new FakeChat();
        chat.permissionOptions = IntStream.rangeClosed(1, 24)
                .mapToObj(index -> new AcpChatPort.PermissionOption("choice-" + index, "Choice " + index)).toList();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 21);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            var area = pilot.findElement("tool-acp.agents");
            pilot.press('x');
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.permissionRequests.poll(5, TimeUnit.SECONDS), "first permission was not requested");

            pauseUntil(pilot, rendered, size, () -> visibleChoices(rendered.get()) != null);
            List<VisibleChoice> visibleChoices = visibleChoices(rendered.get());
            assertTrue(screen(rendered).contains("Permission required:"),
                    "the crowded permission list should retain a non-actionable heading");
            for (VisibleChoice target : visibleChoices) {
                pilot.click(area.x() + 4, target.row());
                PermissionChoice choice = chat.choices.poll(5, TimeUnit.SECONDS);
                assertTrue(choice != null, "mouse click did not resolve the pending permission");
                if (target.index() == 24) {
                    assertTrue(choice.cancelled(), "Decline row must cancel the permission");
                } else {
                    assertEquals("choice-" + target.index(), choice.optionId(),
                            "visible Choice " + target.index() + " row selected the wrong option");
                }
                if (target != visibleChoices.getLast()) {
                    pauseUntil(pilot, rendered, size, () -> !screen(rendered).contains("Permission required:")
                            && screen(rendered).contains("[Enter] Send"));
                    pilot.press('x');
                    pilot.press(KeyCode.ENTER);
                    assertTrue(chat.permissionRequests.poll(5, TimeUnit.SECONDS), "next permission was not requested");
                    pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Permission required:"));
                }
            }
        }
    }

    @Test
    void keyboardSelectionStaysVisibleAcrossCroppedPermissionChoices() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        FakeChat chat = new FakeChat();
        chat.permissionOptions = IntStream.rangeClosed(1, 24)
                .mapToObj(index -> new AcpChatPort.PermissionOption("choice-" + index, "Choice " + index)).toList();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 21);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press('x');
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.permissionRequests.poll(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("› [1] Choice 1"));

            for (int index = 0; index < 19; index++) pilot.press(KeyCode.DOWN);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("› [20] Choice 20"));
            pilot.press(KeyCode.UP);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("› [19] Choice 19"));
            pilot.press(KeyCode.DOWN);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("› [20] Choice 20"));
            pilot.press(KeyCode.ENTER);

            PermissionChoice choice = chat.choices.poll(5, TimeUnit.SECONDS);
            assertTrue(choice != null, "Enter did not resolve the selected permission");
            assertEquals("choice-20", choice.optionId());

            pauseUntil(pilot, rendered, size, () -> !screen(rendered).contains("Permission required:")
                            && screen(rendered).contains("[Enter] Send"));
            pilot.press('x');
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.permissionRequests.poll(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Permission required:"));
            for (int index = 0; index < 24; index++) pilot.press(KeyCode.DOWN);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("› [0] Decline"));
            var area = pilot.findElement("tool-acp.agents");
            pilot.click(area.x() + 4, findRow(rendered.get(), "› [0] Decline"));
            PermissionChoice decline = chat.choices.poll(5, TimeUnit.SECONDS);
            assertTrue(decline != null && decline.cancelled(), "clicking the scrolled Decline row must cancel");
        }
    }

    @Test
    void closingWhileOpenIsPendingDoesNotCloseTheLateSessionOnTheRenderThread() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        BlockingOpenChat chat = new BlockingOpenChat();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        AtomicReference<Thread> renderThread = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> {
            rendered.set(buffer.copy());
            renderThread.compareAndSet(null, Thread.currentThread());
        });
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 24);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opening.await(5, TimeUnit.SECONDS));
            window.shutdown();
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Chat 1"));
            chat.releaseOpen.countDown();
            assertTrue(chat.closed.await(5, TimeUnit.SECONDS));
            assertFalse(chat.closeThread.get() == renderThread.get(), "SDK session close must run off the render thread");
            assertEquals(1, chat.closeCount);
        }
    }

    @Test
    void sessionReadyPostedAfterTheLastFrameIsDrawnWithoutFurtherInput() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        BlockingOpenChat chat = new BlockingOpenChat();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 24);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opening.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Chat 1"));
            assertFalse(screen(rendered).contains("ACP session ready"));
            chat.releaseOpen.countDown();
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
        }
    }

    @Test
    void noRoundedFrameIsDrawnAndTheTabsSitUnderThePaneHeader() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, new FakeChat(), uiWork);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 30);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("+ New"));

            String visible = screen(rendered);
            assertFalse(visible.contains("╭"), visible);
            assertFalse(visible.contains("╰"), visible);
            assertEquals(findRow(rendered.get(), "ACP Agents") + 1, findRow(rendered.get(), "+ New"),
                    "the session tabs must sit directly under the shell pane header\n" + visible);
        }
    }

    @Test
    void thePromptIsABorderedInputBoxThatStopsAboveTheIslandBottomRow() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        FakeChat chat = new FakeChat();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 36);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            var area = pilot.findElement("tool-acp.agents");
            int textRow = findRow(rendered.get(), "[Enter] Send");
            String top = rowWithin(rendered.get(), area, textRow - 1);
            String bottom = rowWithin(rendered.get(), area, textRow + 1);
            assertTrue(top.contains("┌") && top.contains("┐"), "the input box needs its own top border\n" + screen(rendered));
            assertTrue(bottom.contains("└") && bottom.contains("┘"), "the input box needs its own bottom border\n" + screen(rendered));
            assertTrue(textRow + 1 < area.bottom() - 1,
                    "the input box must not share a row with the island border\n" + screen(rendered));
            assertTrue(rowWithin(rendered.get(), area, textRow).contains("Message "),
                    "an empty input shows the agent placeholder\n" + screen(rendered));
            Style boxStyle = themes.idResolver("acp-input").toStyle();
            assertNotNull(boxStyle.fg(), "the #acp-input rule must style the prompt box");
            assertEquals(boxStyle.fg(), rendered.get().get(area.x() + 1, textRow - 1).style().fg(),
                    "the box border takes the #acp-input role\n" + screen(rendered));

            pilot.press('h');
            pilot.press('i');
            pauseUntil(pilot, rendered, size, () -> rowWithin(rendered.get(), area, textRow).contains("> hi"));
            assertFalse(rowWithin(rendered.get(), area, textRow).contains("Message "),
                    "typing text replaces the placeholder\n" + screen(rendered));
        }
    }

    @Test
    void theHeaderNamesTheAgentAndSessionOfTheActiveTab() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        FakeChat chat = new FakeChat();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 36);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            var area = pilot.findElement("tool-acp.agents");
            int headerRow = findRow(rendered.get(), "Configured agent 1");
            int tabRow = findRow(rendered.get(), "[ Chat 1 ]");
            assertEquals(headerRow + 1, tabRow, "the tabs stay under the pane header that names the agent\n" + screen(rendered));
            assertTrue(rowWithin(rendered.get(), area, tabRow).contains("+ New"),
                    "a session header must not hide the New action\n" + screen(rendered));
            assertTrue(rowWithin(rendered.get(), area, tabRow).contains("x Close"),
                    "a session header must not hide the Close action\n" + screen(rendered));

            pilot.press('n', KeyModifiers.CTRL);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Configured agent 2"));
        }
    }

    @Test
    void thePromptBoxUsesAsciiBordersInAsciiIconMode() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        FakeChat chat = new FakeChat();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, IconMode.ASCII);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 36);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            var area = pilot.findElement("tool-acp.agents");
            int textRow = findRow(rendered.get(), "[Enter] Send");
            assertTrue(rowWithin(rendered.get(), area, textRow - 1).contains("+-"), screen(rendered));
            assertTrue(rowWithin(rendered.get(), area, textRow).contains("|> "), screen(rendered));
            assertFalse(rowWithin(rendered.get(), area, textRow - 1).contains("┌"), screen(rendered));
        }
    }

    @Test
    void agentTextCannotInjectTerminalControlSequences() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        FakeChat chat = new FakeChat();
        chat.agentMessage = "before\u001b]0;pwned\u0007after \u009b31mred";
        chat.toolTitle = "Edit\u001b[2Jsource";
        chat.permissionTitle = "R\u001b[3mx";
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press("go");
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Permission required:"));

            String visible = screen(rendered);
            assertTrue(visible.contains("pwned"), visible);
            assertTrue(visible.contains("R [3mx"), visible);
            assertTrue(visible.contains("Edit [2Jsource"), visible);
            visible.codePoints().filter(codePoint -> codePoint != '\n').forEach(codePoint ->
                    assertFalse(Character.isISOControl(codePoint), "control character U+" + Integer.toHexString(codePoint)
                            + " reached the cell buffer\n" + visible));
        }
    }

    @Test
    void cancellingTheTurnAnswersAPendingPermissionInsteadOfLeavingTheAgentBlocked() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        FakeChat chat = new FakeChat();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press("go");
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Permission required:"));

            var area = pilot.findElement("tool-acp.agents");
            pilot.click(area.x() + area.width() - 5, findRow(rendered.get(), "[Enter] Cancel"));

            PermissionChoice choice = chat.choices.poll(5, TimeUnit.SECONDS);
            assertTrue(choice != null && choice.cancelled(), "cancelling the turn must decline the pending permission");
            assertEquals("session-1", chat.cancelled.poll(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> !screen(rendered).contains("Permission required:"));
        }
    }

    @Test
    void simultaneousPermissionRequestsAreAnsweredOneAfterTheOther() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        ParallelPermissionChat chat = new ParallelPermissionChat();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press("go");
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Permission required:"));
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Permission selected:"));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Permission required:"));
            pilot.press(KeyCode.ENTER);

            assertTrue(chat.bothAnswered.await(5, TimeUnit.SECONDS),
                    "the second simultaneous permission request was never answered");
            assertEquals(2, chat.answers.size());
            assertTrue(chat.answers.stream().noneMatch(PermissionChoice::cancelled));
        }
    }

    @Test
    void anOutOfRangePermissionDigitDoesNotDeclineTheRequest() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        FakeChat chat = new FakeChat();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press("go");
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Permission required:"));

            pilot.press('7');
            assertTrue(chat.choices.poll(300, TimeUnit.MILLISECONDS) == null,
                    "a digit without a matching option must leave the permission pending");
            pilot.press('1');
            PermissionChoice choice = chat.choices.poll(5, TimeUnit.SECONDS);
            assertTrue(choice != null && !choice.cancelled());
            assertEquals("allow-once", choice.optionId());
        }
    }

    @Test
    void anUnansweredPermissionIsDeclinedAndReportedAfterTheTimeout() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        FakeChat chat = new FakeChat();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork);
        window.permissionTimeout(Duration.ofMillis(300));
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press("go");
            pilot.press(KeyCode.ENTER);

            PermissionChoice choice = chat.choices.poll(5, TimeUnit.SECONDS);
            assertTrue(choice != null && choice.cancelled(), "an unanswered permission must be declined");
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("timed out")
                    && !screen(rendered).contains("Permission required:"));
        }
    }

    @Test
    void clickingAnUncroppedPermissionRowSelectsThatOption() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        FakeChat chat = new FakeChat();
        chat.permissionOptions = List.of(new AcpChatPort.PermissionOption("allow-once", "Allow once"),
                new AcpChatPort.PermissionOption("allow-always", "Allow always"),
                new AcpChatPort.PermissionOption("reject-once", "Reject once"));
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press("go");
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("[3] Reject once"));

            var area = pilot.findElement("tool-acp.agents");
            pilot.click(area.x() + 4, findRow(rendered.get(), "[2] Allow always"));

            PermissionChoice choice = chat.choices.poll(5, TimeUnit.SECONDS);
            assertTrue(choice != null, "the click did not resolve the permission");
            assertEquals("allow-always", choice.optionId());
        }
    }

    @Test
    void theChangesSectionShowsEachAgentFileWithItsCountsTurnAndEditedMarker() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        Path notes = Files.writeString(Files.createTempDirectory("vintelli-acp-changes-").resolve("notes.txt"), "new line\n");
        ScriptedChat chat = new ScriptedChat(List.of(), List.of());
        chat.changes = List.of(new AcpChatPort.AgentFileChange(notes.toString(), true, "old line\n", true,
                "tool-1", "Rewrite notes", 2, true));
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));

            pilot.press('l', KeyModifiers.CTRL);

            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("notes.txt +1 -1 t2 *"));
            assertTrue(screen(rendered).contains("Changes (1)"), screen(rendered));
            assertTrue(screen(rendered).contains("Rewrite notes"), screen(rendered));
        }
    }

    @Test
    void revertsWaitingForConfirmationAccumulateUntilOneEnterAnswersThemAll() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        Path dir = Files.createTempDirectory("vintelli-acp-pending-revert-");
        String first = Files.writeString(dir.resolve("a.txt"), "a\n").toString();
        String second = Files.writeString(dir.resolve("b.txt"), "b\n").toString();
        ScriptedChat chat = new ScriptedChat(List.of(), List.of());
        chat.changes = List.of(
                new AcpChatPort.AgentFileChange(first, true, "old a\n", true, "tool-a", "Edit a", 1, true),
                new AcpChatPort.AgentFileChange(second, true, "old b\n", true, "tool-b", "Edit b", 1, true));
        chat.editedByHand.add(first);
        chat.editedByHand.add(second);
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press('l', KeyModifiers.CTRL);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("b.txt +1 -1 t1"));
            assertTrue(screen(rendered).contains("a.txt +1 -1 t1"), screen(rendered));

            pilot.press('u', KeyModifiers.CTRL);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("1 edited by hand"));
            pilot.press(KeyCode.DOWN);
            pilot.press('u', KeyModifiers.CTRL);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("2 edited by hand"));
            assertTrue(chat.reverts.isEmpty(), "nothing is reverted before the confirmation");

            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Reverted 2"));
            assertEquals(List.of(first + " confirmed", second + " confirmed"), List.copyOf(chat.reverts));
        }
    }

    @Test
    void altERevertsOnlyTheFilesWrittenByTheLatestTurn() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        Path dir = Files.createTempDirectory("vintelli-acp-turn-revert-");
        String earlier = Files.writeString(dir.resolve("a.txt"), "a\n").toString();
        String latest = Files.writeString(dir.resolve("b.txt"), "b\n").toString();
        ScriptedChat chat = new ScriptedChat(List.of(), List.of());
        chat.changes = List.of(
                new AcpChatPort.AgentFileChange(earlier, true, "old a\n", true, "tool-a", "Edit a", 1, false),
                new AcpChatPort.AgentFileChange(latest, true, "old b\n", true, "tool-b", "Edit b", 2, false));
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press('l', KeyModifiers.CTRL);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("b.txt +1 -1 t2"));

            pilot.press('e', KeyModifiers.ALT);

            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Reverted 1"));
            assertEquals(List.of(latest), List.copyOf(chat.reverts));
        }
    }

    @Test
    void aCompletedEditCardOpensTheDiffOfItsFileWhenClicked() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        Path root = Files.createTempDirectory("vintelli-acp-card-diff-").toRealPath();
        String file = Files.writeString(root.resolve("Main.java"), "new line\n").toString();
        ScriptedChat chat = new ScriptedChat(List.of(), List.of(
                new AcpChatPort.ToolCall("tool-1", "Edit source", "edit_file", "completed", "")));
        chat.changes = List.of(new AcpChatPort.AgentFileChange(file, true, "old line\n", true, "tool-1", "Edit source", 1,
                false));
        BuiltinEditor editor = new BuiltinEditor(root, null, themes::editorPalette);
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, editor, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press("go");
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Edit source"));

            var area = pilot.findElement("tool-acp.agents");
            pilot.click(area.x() + 4, findRow(rendered.get(), "Edit source"));

            pauseUntil(pilot, rendered, size, editor::diffSelected);
        }
    }

    @Test
    void enterOnAChangedFileOpensItsDiffInTheEditor() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        Path root = Files.createTempDirectory("vintelli-acp-enter-diff-").toRealPath();
        String file = Files.writeString(root.resolve("Main.java"), "new line\n").toString();
        ScriptedChat chat = new ScriptedChat(List.of(), List.of());
        chat.changes = List.of(new AcpChatPort.AgentFileChange(file, true, "old line\n", true, "tool-1", "Edit source", 1,
                false));
        BuiltinEditor editor = new BuiltinEditor(root, null, themes::editorPalette);
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, editor, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press('l', KeyModifiers.CTRL);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Main.java +1 -1 t1"));

            pilot.press(KeyCode.ENTER);

            pauseUntil(pilot, rendered, size, editor::diffSelected);
        }
    }

    @Test
    void revertingAChangedFileRestoresTheOpenEditorTextAsOneUndoableEdit() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        Path root = Files.createTempDirectory("vintelli-acp-revert-editor-").toRealPath();
        Path file = root.resolve("Main.java");
        Files.writeString(file, "new line\n");
        ScriptedChat chat = new ScriptedChat(List.of(), List.of());
        chat.changes = List.of(new AcpChatPort.AgentFileChange(file.toString(), true, "old line\n", true, "tool-1",
                "Edit source", 1, false));
        BuiltinEditor editor = new BuiltinEditor(root, null, themes::editorPalette);
        editor.open(new OpenRequest(file, 0));
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, editor, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press('l', KeyModifiers.CTRL);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Main.java +1 -1 t1"));

            pilot.press('u', KeyModifiers.CTRL);

            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Reverted 1"));
            assertEquals("old line\n", editor.openText(file).orElseThrow());
            assertTrue(editor.undo());
            assertEquals("new line\n", editor.openText(file).orElseThrow());
        }
    }

    @Test
    void revertingAFileTheAgentCreatedClosesItsOpenEditorTab() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        Path root = Files.createTempDirectory("vintelli-acp-revert-created-").toRealPath();
        Path file = root.resolve("Created.java");
        Files.writeString(file, "created line\n");
        ScriptedChat chat = new ScriptedChat(List.of(), List.of());
        chat.changes = List.of(new AcpChatPort.AgentFileChange(file.toString(), false, "", true, "tool-1",
                "Create source", 1, false));
        BuiltinEditor editor = new BuiltinEditor(root, null, themes::editorPalette);
        editor.open(new OpenRequest(file, 0));
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, editor, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press('l', KeyModifiers.CTRL);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Changes (1)"));

            pilot.press('u', KeyModifiers.CTRL);

            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Reverted 1"));
            assertTrue(editor.tabs().isEmpty());
            assertTrue(editor.openText(file).isEmpty());
        }
    }

    @Test
    void aThoughtRendersCollapsedAndTheToggleKeyOrAClickExpandsIt() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        ScriptedChat chat = new ScriptedChat(List.of(), List.of(
                new AcpChatPort.Thought("first line\nsecond line"),
                new AcpChatPort.Thought(" more")));
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press("go");
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("▸ Thinking"));
            assertFalse(screen(rendered).contains("second line"), "a collapsed thought must hide its body\n" + screen(rendered));

            pilot.press('r', KeyModifiers.CTRL);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("second line more"));
            assertTrue(screen(rendered).contains("▾ Thinking"), screen(rendered));

            pilot.press('r', KeyModifiers.CTRL);
            pauseUntil(pilot, rendered, size, () -> !screen(rendered).contains("second line more"));

            var area = pilot.findElement("tool-acp.agents");
            pilot.click(area.x() + 4, findRow(rendered.get(), "▸ Thinking"));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("second line more"));
        }
    }

    @Test
    void aStatusOnlyToolUpdateKeepsTheTitleAndKindOfItsCard() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        ScriptedChat chat = new ScriptedChat(List.of(), List.of(
                new AcpChatPort.ToolCall("tool-read", "Read a", "read", "pending", ""),
                new AcpChatPort.ToolCall("tool-read", null, null, "completed", null)));
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press("go");
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("completed"));
            assertTrue(screen(rendered).contains("◆ Read a · read · completed"), screen(rendered));
            assertFalse(screen(rendered).contains("Tool call"), screen(rendered));
        }
    }

    @Test
    void aSecondPlanUpdatesAnEntryStatusInPlaceAndIsShownOnce() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        ScriptedChat chat = new ScriptedChat(List.of(), List.of(
                new AcpChatPort.Plan(List.of(
                        new AcpChatPort.PlanEntry("read the notes", "pending", "high"),
                        new AcpChatPort.PlanEntry("edit the code", "pending", "medium"))),
                new AcpChatPort.Message("working"),
                new AcpChatPort.Plan(List.of(
                        new AcpChatPort.PlanEntry("read the notes", "completed", "high"),
                        new AcpChatPort.PlanEntry("edit the code", "in_progress", "medium")))));
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press("go");
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("◐ edit the code"));

            String visible = screen(rendered);
            assertTrue(visible.contains("☑ read the notes"), visible);
            assertFalse(visible.contains("☐ read the notes"), visible);
            assertEquals(1, occurrences(visible, "read the notes"), visible);
            assertEquals(1, occurrences(visible, "Plan"), visible);
        }
    }

    @Test
    void thePlanFallsBackToAsciiMarkersInAsciiIconMode() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        ScriptedChat chat = new ScriptedChat(List.of(), List.of(
                new AcpChatPort.Plan(List.of(
                        new AcpChatPort.PlanEntry("read the notes", "completed", "high"),
                        new AcpChatPort.PlanEntry("edit the code", "in_progress", "medium"),
                        new AcpChatPort.PlanEntry("ship it", "pending", "low")))));
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, IconMode.ASCII);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));
            pilot.press("go");
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("[ ] ship it"));

            String visible = screen(rendered);
            assertTrue(visible.contains("[x] read the notes"), visible);
            assertTrue(visible.contains("[~] edit the code"), visible);
            assertFalse(visible.contains("☑"), visible);
        }
    }

    @Test
    void aReplayedUserPromptRendersAsAUserPromptAndNeverMergesWithATypedOne() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        ScriptedChat chat = new ScriptedChat(List.of(
                new AcpChatPort.UserMessage("earlier question"),
                new AcpChatPort.Message("earlier answer"),
                new AcpChatPort.UserMessage("unanswered question")), List.of());
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("You unanswered question"));

            String visible = screen(rendered);
            assertTrue(visible.contains("You earlier question"), visible);
            assertTrue(visible.contains("Agent earlier answer"), visible);
            assertTrue(findRow(rendered.get(), "You earlier question") < findRow(rendered.get(), "Agent earlier answer"),
                    visible);

            pilot.press('g');
            pilot.press('o');
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("You go"));
            assertTrue(screen(rendered).contains("You unanswered question"),
                    "a typed prompt must not merge into the unanswered replayed prompt\n" + screen(rendered));
        }
    }

    @Test
    void slashOpensTheCommandPopupFiltersAndEnterInsertsTheCommandWithoutSending() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        ScriptedChat chat = new ScriptedChat(List.of(new AcpChatPort.AvailableCommands(List.of(
                new AcpChatPort.Command("plan", "Draft a plan", "task to plan"),
                new AcpChatPort.Command("review", "Review the diff", "")))), List.of());
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));

            pilot.press('/');
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("› /plan task to plan")
                    && screen(rendered).contains("/review"));
            pilot.press(KeyCode.DOWN);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("› /review"));
            pilot.press(KeyCode.UP);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("› /plan task to plan"));

            pilot.press('r');
            pilot.press('e');
            pauseUntil(pilot, rendered, size, () -> !screen(rendered).contains("/plan"));
            assertTrue(screen(rendered).contains("› /review  Review the diff"), screen(rendered));

            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("> /review  [Enter] Send"));
            assertFalse(screen(rendered).contains("Review the diff"), "the popup must close after the insert\n" + screen(rendered));
            assertFalse(screen(rendered).contains("You /review"), "Enter on the popup must insert, not send\n" + screen(rendered));
        }
    }

    @Test
    void escapeClosesTheCommandPopupAndTabInsertsTheCommand() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        ScriptedChat chat = new ScriptedChat(List.of(new AcpChatPort.AvailableCommands(List.of(
                new AcpChatPort.Command("plan", "Draft a plan", "task to plan")))), List.of());
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));

            pilot.press('/');
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("› /plan task to plan"));
            pilot.press(KeyCode.ESCAPE);
            pauseUntil(pilot, rendered, size, () -> !screen(rendered).contains("› /plan task to plan"));
            assertTrue(screen(rendered).contains("> / [Enter] Send"), screen(rendered));
            assertTrue(screen(rendered).contains("[ Chat 1 ]"), "Escape must close the popup, not the conversation\n" + screen(rendered));

            pilot.press('p');
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("› /plan task to plan"));
            pilot.press(KeyCode.TAB);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("> /plan  [Enter] Send"));
            assertFalse(screen(rendered).contains("You /plan"), screen(rendered));
        }
    }

    @Test
    void aSlashIsPlainTextAndNoModeIsShownWhenTheAgentOffersNoCommandsOrModes() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        ScriptedChat chat = new ScriptedChat(List.of(), List.of());
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("ACP session ready"));

            pilot.press('/');
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("> / [Enter] Send"));
            assertFalse(screen(rendered).contains("›"), "no popup without commands\n" + screen(rendered));
            assertFalse(screen(rendered).contains("Mode:"), screen(rendered));
            pilot.press(KeyCode.TAB, KeyModifiers.SHIFT);
            assertNull(chat.modeChanges.poll(300, TimeUnit.MILLISECONDS), "Shift+Tab must not switch modes without modes");
        }
    }

    @Test
    void shiftTabCyclesTheModeShownInTheHeaderAndCallsSetMode() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        ScriptedChat chat = new ScriptedChat(List.of(
                new AcpChatPort.AvailableModes(List.of(
                        new AcpChatPort.Mode("plan", "Plan", "Plans the change"),
                        new AcpChatPort.Mode("edit", "Edit", "Edits files"))),
                new AcpChatPort.CurrentMode("plan")), List.of());
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork, IconMode.NERD);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            assertTrue(chat.opened.await(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Mode: Plan"));

            pilot.press(KeyCode.TAB, KeyModifiers.SHIFT);
            assertEquals("edit", chat.modeChanges.poll(5, TimeUnit.SECONDS));
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Mode: Edit"));

            pilot.press(KeyCode.TAB, KeyModifiers.SHIFT);
            assertEquals("plan", chat.modeChanges.poll(5, TimeUnit.SECONDS), "the cycle must wrap to the first mode");
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Mode: Plan"));
        }
    }

    @Test
    void theEmptyCatalogNoticeNamesTheInstalledAgentRequirement() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, new NoAgentChat(), uiWork);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("No ACP agent is available."));
            var area = pilot.findElement("tool-acp.agents");
            String notice = "No ACP agent is available. Install a supported agent on the PATH and restart Vintelli (docs/acp-agents.md).";
            assertTrue(paneText(rendered.get(), area).contains(notice), paneText(rendered.get(), area));
            assertFalse(screen(rendered).contains("vintelli.acp.enabled"), screen(rendered));
        }
    }

    @Test
    void unavailableRowsNameOneReasonReadyRowsShowNoHintAndEnterNamesTheNextStep() throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue uiWork = new UiWorkQueue();
        HintChat chat = new HintChat(List.of(
                new AcpChatPort.Agent("pi", "pi", true, ""),
                new AcpChatPort.Agent("claude", "Claude Code", false, "Executable not found: claude-agent-acp",
                        AcpChatPort.Unavailability.NOT_ON_PATH),
                new AcpChatPort.Agent("opencode", "OpenCode", false, "Authentication required",
                        AcpChatPort.Unavailability.LOGIN_NEEDED),
                new AcpChatPort.Agent("old", "Old", false, "Unsupported protocol version\nthe agent refuses this client",
                        AcpChatPort.Unavailability.HANDSHAKE_FAILED)));
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, uiWork);
        AtomicReference<Buffer> rendered = new AtomicReference<>();
        window.observeRenderedBuffer(buffer -> rendered.set(buffer.copy()));
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(uiWork);
        Size size = new Size(120, 42);
        try (ToolkitTestRunner test = runShell(shell, size)) {
            Pilot pilot = test.pilot();
            pilot.press('8', KeyModifiers.ALT);
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("handshake failed"));
            String picker = screen(rendered);
            assertTrue(lineAfter(picker, "Claude Code (unavailable)").contains("not on PATH"), picker);
            assertTrue(lineAfter(picker, "OpenCode (unavailable)").contains("login needed"), picker);
            assertTrue(lineAfter(picker, "Old (unavailable)").contains("handshake failed"), picker);
            assertFalse(picker.contains("the agent refuses this client"), picker);
            String ready = lineContaining(picker, "pi (ready)");
            assertTrue(ready.contains("pi (ready)"), picker);
            assertFalse(ready.contains("PATH") || ready.contains("login") || ready.contains("handshake"), ready);
            assertTrue(lineAfter(picker, "pi (ready)").contains("Claude Code (unavailable)"), picker);

            pilot.press(KeyCode.DOWN);
            pilot.press(KeyCode.ENTER);
            pauseUntil(pilot, rendered, size, () -> screen(rendered).contains("Install the agent"));
            assertTrue(screen(rendered).contains("docs/acp-agents.md"), screen(rendered));
            assertTrue(chat.opened.isEmpty(), "an unavailable agent must not start");
        }
    }

    private static String lineAfter(String screen, String text) {
        List<String> all = screen.lines().toList();
        for (int index = 0; index < all.size() - 1; index++) {
            if (all.get(index).contains(text)) return all.get(index + 1);
        }
        return "";
    }

    private static String lineContaining(String screen, String text) {
        return screen.lines().filter(line -> line.contains(text)).findFirst().orElse("");
    }

    private static String paneText(Buffer buffer, Rect area) {
        StringBuilder text = new StringBuilder();
        for (int row = area.y(); row < area.y() + area.height(); row++) {
            for (int column = area.x(); column < area.x() + area.width(); column++) text.append(buffer.get(column, row).symbol());
            text.append(' ');
        }
        return text.toString().replaceAll("\\s+", " ");
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int index = text.indexOf(needle); index >= 0; index = text.indexOf(needle, index + needle.length())) {
            count++;
        }
        return count;
    }

    private static ToolkitTestRunner runShell(VintelliShell shell, Size size) throws Exception {
        ToolkitTestRunner test = ToolkitTestRunner.runTest(shell::root, size);
        test.runner().styleEngine(shell.themes().engine());
        test.runner().eventRouter().addGlobalHandler(shell);
        shell.bindQuit(test.runner()::quit);
        return test;
    }

    private static void pauseUntil(Pilot pilot, AtomicReference<Buffer> rendered, Size size,
            BooleanSupplier condition) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            pilot.resize(size);
            pilot.pause(Duration.ofMillis(30));
        }
        assertTrue(condition.getAsBoolean(), "the TamboUI pilot render did not reach the expected state:\n"
                + screen(rendered));
    }

    private static String screen(AtomicReference<Buffer> captured) {
        Buffer buffer = captured.get();
        if (buffer == null) return "";
        StringBuilder text = new StringBuilder();
        for (int row = 0; row < buffer.height(); row++) {
            for (int column = 0; column < buffer.width(); column++) text.append(buffer.get(column, row).symbol());
            text.append('\n');
        }
        return text.toString();
    }

    private static String rowWithin(Buffer buffer, Rect area, int row) {
        StringBuilder text = new StringBuilder();
        for (int column = area.x(); column < area.x() + area.width(); column++) text.append(buffer.get(column, row).symbol());
        return text.toString();
    }

    private static int findRow(Buffer buffer, String text) {
        for (int row = 0; row < buffer.height(); row++) {
            StringBuilder line = new StringBuilder();
            for (int column = 0; column < buffer.width(); column++) line.append(buffer.get(column, row).symbol());
            if (line.toString().contains(text)) return row;
        }
        throw new AssertionError("rendered buffer did not contain: " + text);
    }

    private static List<VisibleChoice> visibleChoices(Buffer buffer) {
        if (buffer == null) return null;
        List<VisibleChoice> choices = new ArrayList<>();
        int headerRow = -1;
        for (int row = 0; row < buffer.height(); row++) {
            StringBuilder line = new StringBuilder();
            for (int column = 0; column < buffer.width(); column++) line.append(buffer.get(column, row).symbol());
            if (line.toString().contains("Permission required:")) {
                headerRow = row;
                break;
            }
        }
        if (headerRow < 0) return null;
        for (int row = headerRow + 1; row < buffer.height(); row++) {
            StringBuilder line = new StringBuilder();
            for (int column = 0; column < buffer.width(); column++) line.append(buffer.get(column, row).symbol());
            int bracket = line.indexOf("[");
            int close = bracket < 0 ? -1 : line.indexOf("]", bracket);
            if (bracket >= 0 && close > bracket + 1) {
                try {
                    choices.add(new VisibleChoice("0".equals(line.substring(bracket + 1, close))
                            ? 24 : Integer.parseInt(line.substring(bracket + 1, close)), row));
                } catch (NumberFormatException ignored) { }
            }
        }
        return choices.isEmpty() ? null : choices;
    }

    private static void assertDiffStyle(Buffer buffer, String text, Style style) {
        for (int row = 0; row < buffer.height(); row++) {
            StringBuilder line = new StringBuilder();
            for (int column = 0; column < buffer.width(); column++) line.append(buffer.get(column, row).symbol());
            int column = line.indexOf(text);
            if (column >= 0) {
                assertEquals(style.fg(), buffer.get(column, row).style().fg(), line.toString());
                return;
            }
        }
        throw new AssertionError("rendered buffer did not contain diff line: " + text);
    }

    private static final class FakeChat implements AcpChatPort {
        private final CountDownLatch opened = new CountDownLatch(1);
        private final CountDownLatch permission = new CountDownLatch(1);
        private final CountDownLatch promptCompleted = new CountDownLatch(1);
        private final AtomicReference<PermissionChoice> choice = new AtomicReference<>();
        private final LinkedBlockingQueue<PermissionChoice> choices = new LinkedBlockingQueue<>();
        private final LinkedBlockingQueue<Boolean> permissionRequests = new LinkedBlockingQueue<>();
        private List<AcpChatPort.PermissionOption> permissionOptions =
                List.of(new AcpChatPort.PermissionOption("allow-once", "Allow once"));
        private final LinkedBlockingQueue<String> cancelled = new LinkedBlockingQueue<>();
        private volatile String agentMessage = "Hello **agent**.\n\n- streamed";
        private volatile String toolTitle = "Edit source";
        private volatile String permissionTitle = "Run tool";
        private Consumer<Update> updates;
        private Function<PermissionRequest, PermissionChoice> permissionHandler;

        @Override public boolean isConfigured() { return true; }

        @Override
        public String openSession(Consumer<Update> updates,
                Function<PermissionRequest, PermissionChoice> permissionHandler) {
            this.updates = updates;
            this.permissionHandler = permissionHandler;
            opened.countDown();
            return "session-1";
        }

        @Override
        public String prompt(String sessionId, String text) {
            updates.accept(new AcpChatPort.Message(agentMessage));
            updates.accept(new AcpChatPort.ToolCall("tool-1", toolTitle, "edit_file", "completed",
                    "--- a/Main.java\n+++ b/Main.java\n- old line\n+ new line\n"));
            permission.countDown();
            permissionRequests.offer(true);
            PermissionChoice selected = permissionHandler.apply(new PermissionRequest("tool-2", permissionTitle, permissionOptions));
            choice.set(selected);
            choices.offer(selected);
            updates.accept(new AcpChatPort.Message("Permission choice: " + selected.optionId()));
            promptCompleted.countDown();
            return "end_turn";
        }

        @Override public void cancel(String sessionId) { cancelled.offer(sessionId); }
        @Override public void close(String sessionId) { }
    }

    private record VisibleChoice(int index, int row) { }

    private static final class BlockingOpenChat implements AcpChatPort {
        private final CountDownLatch opening = new CountDownLatch(1);
        private final CountDownLatch releaseOpen = new CountDownLatch(1);
        private final CountDownLatch closed = new CountDownLatch(1);
        private final AtomicReference<Thread> closeThread = new AtomicReference<>();
        private volatile int closeCount;

        @Override public boolean isConfigured() { return true; }
        @Override public String openSession(Consumer<Update> updates,
                Function<PermissionRequest, PermissionChoice> permissionHandler) {
            opening.countDown();
            awaitRelease();
            return "late-session";
        }

        private void awaitRelease() {
            boolean interrupted = false;
            try {
                while (releaseOpen.getCount() > 0) {
                    try {
                        if (!releaseOpen.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("open not released");
                    } catch (InterruptedException interruption) {
                        interrupted = true;
                    }
                }
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
        @Override public String prompt(String sessionId, String text) { return "end_turn"; }
        @Override public void cancel(String sessionId) { }
        @Override public void close(String sessionId) {
            closeThread.set(Thread.currentThread());
            closeCount++;
            closed.countDown();
        }
    }

    private static final class ScriptedChat implements AcpChatPort {
        private final CountDownLatch opened = new CountDownLatch(1);
        private final LinkedBlockingQueue<String> modeChanges = new LinkedBlockingQueue<>();
        private final List<Update> replayed;
        private final List<Update> turn;
        private volatile List<AcpChatPort.AgentFileChange> changes = List.of();
        private final Set<String> editedByHand = ConcurrentHashMap.newKeySet();
        private final List<String> reverts = Collections.synchronizedList(new ArrayList<>());
        private Consumer<Update> updates;

        private ScriptedChat(List<Update> replayed, List<Update> turn) {
            this.replayed = replayed;
            this.turn = turn;
        }

        @Override public boolean isConfigured() { return true; }

        @Override
        public String openSession(Consumer<Update> updates, Function<PermissionRequest, PermissionChoice> permissionHandler) {
            this.updates = updates;
            replayed.forEach(updates);
            opened.countDown();
            return "session-1";
        }

        @Override
        public String prompt(String sessionId, String text) {
            turn.forEach(updates);
            return "end_turn";
        }

        @Override
        public List<AcpChatPort.AgentFileChange> fileChanges(String sessionId) {
            return changes;
        }

        @Override
        public AcpChatPort.RevertOutcome revertFileChange(String sessionId, String path, boolean confirmed) {
            if (editedByHand.contains(path) && !confirmed) {
                return AcpChatPort.RevertOutcome.NEEDS_CONFIRMATION;
            }
            reverts.add(confirmed ? path + " confirmed" : path);
            return AcpChatPort.RevertOutcome.REVERTED;
        }

        @Override public void cancel(String sessionId) { }

        @Override
        public void setMode(String sessionId, String modeId) {
            modeChanges.offer(modeId);
            updates.accept(new AcpChatPort.CurrentMode(modeId));
        }

        @Override public void close(String sessionId) { }
    }

    private static final class HintChat implements AcpChatPort {
        private final List<Agent> agents;
        private final List<String> opened = Collections.synchronizedList(new ArrayList<>());

        private HintChat(List<Agent> agents) { this.agents = agents; }

        @Override public boolean isConfigured() { return true; }
        @Override public List<Agent> agents() { return agents; }

        @Override
        public String openSession(Consumer<Update> updates, Function<PermissionRequest, PermissionChoice> permissionHandler) {
            throw new IllegalStateException("the picker must pass the selected agent id");
        }

        @Override
        public String openSession(String agentId, Consumer<Update> updates, Function<PermissionRequest, PermissionChoice> permissionHandler) {
            opened.add(agentId);
            return agentId;
        }

        @Override public String prompt(String sessionId, String text) { throw new IllegalStateException("no session"); }
        @Override public void cancel(String sessionId) { }
        @Override public void close(String sessionId) { }
    }

    private static final class NoAgentChat implements AcpChatPort {
        @Override public boolean isConfigured() { return false; }
        @Override public List<Agent> agents() { return List.of(); }

        @Override
        public String openSession(Consumer<Update> updates, Function<PermissionRequest, PermissionChoice> permissionHandler) {
            throw new IllegalStateException("no agent is available");
        }

        @Override public String prompt(String sessionId, String text) { throw new IllegalStateException("no session"); }
        @Override public void cancel(String sessionId) { }
        @Override public void close(String sessionId) { }
    }

    private static final class ParallelPermissionChat implements AcpChatPort {
        private final CountDownLatch bothAnswered = new CountDownLatch(2);
        private final List<PermissionChoice> answers = Collections.synchronizedList(new ArrayList<>());
        private Function<PermissionRequest, PermissionChoice> permissionHandler;

        @Override public boolean isConfigured() { return true; }

        @Override
        public String openSession(Consumer<Update> updates, Function<PermissionRequest, PermissionChoice> handler) {
            this.permissionHandler = handler;
            return "session-1";
        }

        @Override
        public String prompt(String sessionId, String text) {
            List<AcpChatPort.PermissionOption> options = List.of(new AcpChatPort.PermissionOption("allow-once", "Allow once"));
            try (ExecutorService callbacks = Executors.newFixedThreadPool(2)) {
                List<Future<?>> requests = List.of("First", "Second").stream().<Future<?>>map(title -> callbacks.submit(() -> {
                    answers.add(permissionHandler.apply(new PermissionRequest(title, title + " tool", options)));
                    bothAnswered.countDown();
                })).toList();
                for (Future<?> request : requests) {
                    try {
                        request.get(10, TimeUnit.SECONDS);
                    } catch (Exception unanswered) {
                        callbacks.shutdownNow();
                        throw new IllegalStateException(unanswered);
                    }
                }
            }
            return "end_turn";
        }

        @Override public void cancel(String sessionId) { }
        @Override public void close(String sessionId) { }
    }
}
