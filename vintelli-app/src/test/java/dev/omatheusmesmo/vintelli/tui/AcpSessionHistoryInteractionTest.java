package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.Consumer;
import java.util.function.Function;

import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort;
import dev.omatheusmesmo.vintelli.api.acp.UnsupportedAcpSessionException;
import dev.tamboui.layout.Size;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyModifiers;
import org.junit.jupiter.api.Test;

class AcpSessionHistoryInteractionTest {

    private static final Duration WAIT = Duration.ofSeconds(5);

    @Test
    void historyListsNewestFirstThenReopensTheChosenSessionAndAcceptsAPrompt() throws Exception {
        HistoryChat chat = new HistoryChat();
        try (ToolWindowPilotFixture fixture = fixture(chat)) {
            fixture.press('8', KeyModifiers.ALT);
            fixture.press('o', KeyModifiers.CTRL);
            assertTrue(fixture.await(() -> fixture.renderedText().contains("Newer session"), WAIT), fixture.renderedText());
            String list = fixture.renderedText();
            assertTrue(list.indexOf("Newer session") < list.indexOf("Older session"), list);

            fixture.press(KeyCode.ENTER);
            assertTrue(fixture.await(() -> fixture.renderedText().contains("ACP session ready"), WAIT),
                    fixture.renderedText());
            String transcript = fixture.renderedText();
            assertTrue(transcript.contains("replayed question"), transcript);
            assertTrue(transcript.contains("replayed answer"), transcript);
            assertTrue(transcript.contains("Newer session"), transcript);
            assertFalse(transcript.contains("Earlier sessions:"), transcript);
            assertEquals(List.of("newer-session"), chat.loads);

            fixture.press('g');
            fixture.press('o');
            fixture.press(KeyCode.ENTER);
            assertTrue(fixture.await(() -> fixture.renderedText().contains("chunk:go"), WAIT), fixture.renderedText());
            assertEquals(List.of("go"), chat.prompts);
        }
    }

    @Test
    void anAgentWithoutSessionListingShowsItsReasonAndStartsNoSession() throws Exception {
        HistoryChat chat = new HistoryChat();
        try (ToolWindowPilotFixture fixture = fixture(chat)) {
            fixture.press('8', KeyModifiers.ALT);
            fixture.press(KeyCode.ENTER);
            fixture.press(KeyCode.DOWN);
            fixture.press('o', KeyModifiers.CTRL);
            assertTrue(fixture.await(() -> {
                String text = fixture.renderedText();
                return text.contains("unavailable") && text.contains("listing");
            }, WAIT), fixture.renderedText());

            fixture.press(KeyCode.ENTER);
            assertFalse(fixture.renderedText().contains("Plain agent 1"), fixture.renderedText());
            assertTrue(chat.opened.isEmpty(), "no conversation may start for an unsupported agent");
            assertTrue(chat.loads.isEmpty(), "no stored session may be loaded for an unsupported agent");
        }
    }

    @Test
    void aFailedListingShowsTheErrorLineInTheHistory() throws Exception {
        HistoryChat chat = new HistoryChat();
        try (ToolWindowPilotFixture fixture = fixture(chat)) {
            fixture.press('8', KeyModifiers.ALT);
            fixture.press(KeyCode.ENTER);
            fixture.press(KeyCode.DOWN);
            fixture.press(KeyCode.DOWN);
            fixture.press('o', KeyModifiers.CTRL);
            assertTrue(fixture.await(() -> {
                String text = fixture.renderedText();
                return text.contains("Could not list") && text.contains("socket");
            }, WAIT), fixture.renderedText());
            assertTrue(chat.opened.isEmpty());
        }
    }

    private static ToolWindowPilotFixture fixture(HistoryChat chat) throws Exception {
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue queue = new UiWorkQueue();
        AcpAgentsToolWindow window = new AcpAgentsToolWindow(() -> themes, chat, queue);
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(window), new ShellState(), themes));
        shell.useUiWorkQueue(queue);
        return ToolWindowPilotFixture.open(shell, new Size(120, 30));
    }

    private static final class HistoryChat implements AcpChatPort {
        private final List<Agent> agents = List.of(new Agent("sessions", "Sessions agent", true, ""),
                new Agent("plain", "Plain agent", true, ""),
                new Agent("broken", "Broken agent", true, ""));
        private final LinkedBlockingQueue<String> opened = new LinkedBlockingQueue<>();
        private final List<String> loads = new CopyOnWriteArrayList<>();
        private final List<String> prompts = new CopyOnWriteArrayList<>();
        private final Map<String, Consumer<Update>> updatesBySession = new ConcurrentHashMap<>();

        @Override public boolean isConfigured() { return true; }

        @Override public List<Agent> agents() { return agents; }

        @Override
        public String openSession(Consumer<Update> updates, Function<PermissionRequest, PermissionChoice> permissions) {
            throw new AssertionError("The picker must pass the selected agent id");
        }

        @Override
        public String openSession(String agentId, Consumer<Update> updates,
                Function<PermissionRequest, PermissionChoice> permissions) {
            opened.add(agentId);
            return bind("new-" + agentId, updates);
        }

        @Override
        public List<SessionSummary> listSessions(String agentId) {
            if ("plain".equals(agentId)) {
                throw new UnsupportedAcpSessionException("agent plain does not support listing sessions");
            }
            if ("broken".equals(agentId)) {
                throw new IllegalStateException("socket closed");
            }
            return List.of(new SessionSummary("older-session", "Older session", "2026-01-02T10:00:00Z"),
                    new SessionSummary("newer-session", "Newer session", "2026-03-04T09:30:00Z"));
        }

        @Override
        public String loadSession(String agentId, String remoteSessionId, Consumer<Update> updates,
                Function<PermissionRequest, PermissionChoice> permissions) {
            loads.add(remoteSessionId);
            updates.accept(new UserMessage("replayed question"));
            updates.accept(new Message("replayed answer"));
            return bind("live-" + remoteSessionId, updates);
        }

        @Override
        public String prompt(String sessionId, String text) {
            prompts.add(text);
            updatesBySession.get(sessionId).accept(new Message("chunk:" + text));
            return "end_turn";
        }

        @Override public void cancel(String sessionId) { }

        @Override public void close(String sessionId) { }

        private String bind(String sessionId, Consumer<Update> updates) {
            updatesBySession.put(sessionId, updates);
            return sessionId;
        }
    }
}
