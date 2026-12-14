package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

import dev.omatheusmesmo.vintelli.acp.AcpChatService;
import dev.omatheusmesmo.vintelli.acp.EchoAcpAgentEmbeddedContextResource;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort;
import dev.omatheusmesmo.vintelli.api.capability.EditorBridge;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.tamboui.layout.Size;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyModifiers;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

@QuarkusTest
@WithTestResource(EchoAcpAgentEmbeddedContextResource.class)
class AgentContextAttachmentInteractionTest {

    private static final Size VIEWPORT = new Size(120, 30);
    private static final KeyModifiers CTRL_ALT = KeyModifiers.of(true, true, false);
    private static final String CHIP = "[Main.java:1-2]";

    @Inject
    AcpChatService service;

    Path project;

    @Test
    void selectionAddedFromTheEditorIsSentToTheTwinAsAnEmbeddedResource() throws Exception {
        project = Files.createTempDirectory(Path.of("target").toAbsolutePath().normalize(), "attach-").toRealPath();
        Path main = Files.writeString(project.resolve("Main.java"), "alpha\nbeta");
        ShellThemes themes = new ShellThemes(ShellThemes.DEFAULT_THEME, (Path) null);
        UiWorkQueue queue = new UiWorkQueue();
        ReplyRecordingChat chat = new ReplyRecordingChat(service);
        BuiltinEditor editor = new BuiltinEditor(project, null, themes::editorPalette);
        editor.open(new EditorBridge.OpenRequest(main, 0));
        editor.selectAll();
        AcpAgentsToolWindow agents = new AcpAgentsToolWindow(() -> themes, chat, queue);
        VintelliShell shell = new VintelliShell(ShellConfig.of(List.of(agents, editor), new ShellState(), themes));
        shell.useUiWorkQueue(queue);
        try (ToolWindowPilotFixture fixture = ToolWindowPilotFixture.open(shell, VIEWPORT)) {
            fixture.press('a', CTRL_ALT);
            assertTrue(fixture.await(() -> fixture.renderedText().contains("Choose an agent"), Duration.ofSeconds(10)),
                    fixture.renderedText());
            clickConfiguredAgent(fixture);
            assertTrue(fixture.await(() -> fixture.renderedText().contains(CHIP), Duration.ofSeconds(10)),
                    fixture.renderedText());

            for (char letter : "attachments".toCharArray()) {
                fixture.press(letter);
            }
            for (int attempt = 0; attempt < 60 && fixture.renderedText().contains(CHIP); attempt++) {
                fixture.press(KeyCode.ENTER);
            }

            String reply = chat.replies.poll(10, TimeUnit.SECONDS);
            assertEquals("result:blocks=resource:" + main.toUri() + "#L1-2=alpha\\nbeta", reply);
        } finally {
            for (String id : service.activeSessionIds()) {
                service.close(id);
            }
        }
    }

    private static void clickConfiguredAgent(ToolWindowPilotFixture fixture) {
        String[] rows = fixture.renderedText().split("\n");
        for (int row = 0; row < rows.length; row++) {
            int column = rows[row].indexOf("Configured agent");
            if (column >= 0) {
                fixture.pilot().click(column, row);
                return;
            }
        }
        throw new AssertionError("Configured agent row missing\n" + fixture.renderedText());
    }

    private static final class ReplyRecordingChat implements AcpChatPort {
        private final AcpChatService delegate;
        private final LinkedBlockingQueue<String> replies = new LinkedBlockingQueue<>();

        private ReplyRecordingChat(AcpChatService delegate) {
            this.delegate = delegate;
        }

        @Override public boolean isConfigured() { return delegate.isConfigured(); }
        @Override public List<Agent> agents() { return delegate.agents(); }

        @Override
        public String openSession(Consumer<Update> updates, Function<PermissionRequest, PermissionChoice> permissionHandler) {
            return delegate.openSession(updates, permissionHandler);
        }

        @Override
        public String openSession(String agentId, Consumer<Update> updates,
                Function<PermissionRequest, PermissionChoice> permissionHandler) {
            return delegate.openSession(agentId, update -> {
                if (update instanceof Message message) {
                    replies.add(message.text());
                }
                updates.accept(update);
            }, permissionHandler);
        }

        @Override public String prompt(String sessionId, String text) { return delegate.prompt(sessionId, text); }

        @Override
        public String prompt(String sessionId, String text, List<ContextAttachment> attachments) {
            return delegate.prompt(sessionId, text, attachments);
        }

        @Override public void cancel(String sessionId) { delegate.cancel(sessionId); }
        @Override public void close(String sessionId) { delegate.close(sessionId); }
    }
}
