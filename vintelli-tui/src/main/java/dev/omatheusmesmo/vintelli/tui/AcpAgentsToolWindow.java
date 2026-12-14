package dev.omatheusmesmo.vintelli.tui;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.PermissionChoice;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.PermissionOption;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.PermissionRequest;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.ToolCall;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.Update;
import dev.omatheusmesmo.vintelli.api.acp.UnsupportedAcpSessionException;
import dev.omatheusmesmo.vintelli.tui.icons.FileIcons;
import dev.omatheusmesmo.vintelli.tui.icons.IconMode;
import dev.omatheusmesmo.vintelli.tui.keymap.KeyActions;
import dev.tamboui.buffer.Buffer;
import dev.tamboui.layout.Rect;
import dev.tamboui.markdown.MarkdownView;
import dev.tamboui.style.Style;
import dev.tamboui.style.Overflow;
import dev.tamboui.terminal.Frame;
import dev.tamboui.text.Line;
import dev.tamboui.text.Span;
import dev.tamboui.text.Text;
import dev.tamboui.tui.event.KeyCode;
import dev.tamboui.tui.event.KeyEvent;
import dev.tamboui.tui.event.MouseEvent;
import dev.tamboui.widgets.paragraph.Paragraph;
import jakarta.annotation.PreDestroy;
import jakarta.inject.Inject;
import jakarta.inject.Provider;
import jakarta.inject.Singleton;

/** Persistent ACP chat sessions, streamed into the terminal shell. */
@Singleton
public final class AcpAgentsToolWindow implements ToolWindow {

    private static final String CHAT_GLYPH = "";
    private static final int MAX_BLOCKS = 250;
    private static final int MAX_DIFF_LINES = 80;
    private static final int MAX_THOUGHT_LINES = 120;
    private static final int MAX_PROMPT_CHARS = 32_000;
    private static final int MAX_COMMAND_ROWS = 8;
    private static final int TAB_ROW = 0;
    private static final int TRANSCRIPT_TOP = 1;
    private static final int CONTENT_INSET = 1;
    private static final Duration DEFAULT_PERMISSION_TIMEOUT = Duration.ofMinutes(10);
    private static final String ACP_NEW = KeyActions.ACP_CHAT_NEW;
    private static final String ACP_SEND = KeyActions.ACP_CHAT_SEND;
    private static final String ACP_CANCEL = KeyActions.ACP_CHAT_CANCEL;
    private static final String ACP_PERMISSION = KeyActions.ACP_CHAT_PERMISSION;
    private static final String ACP_CLOSE = KeyActions.ACP_CHAT_CLOSE;
    private static final String ACP_SELECT_TAB = KeyActions.ACP_CHAT_SELECT_TAB;
    private static final String ACP_THOUGHT_TOGGLE = "acp.chat.thought-toggle";
    private static final String ACP_COMMAND_COMPLETE = "acp.chat.command-complete";
    private static final String ACP_COMMAND_DISMISS = "acp.chat.command-dismiss";
    private static final String ACP_MODE_CYCLE = "acp.chat.mode-cycle";
    private static final String ACP_HISTORY = KeyActions.ACP_CHAT_HISTORY;
    private static final String ACP_HISTORY_OPEN = "acp.chat.history-open";

    private final Provider<ShellThemes> themes;
    private final AcpChatPort chat;
    private final UiWorkQueue uiWork;
    private final IconMode iconMode;
    private final ExecutorService worker = Executors.newVirtualThreadPerTaskExecutor();
    private final List<ChatSession> sessions = new ArrayList<>();
    private final List<TabHit> renderedTabs = new ArrayList<>();
    private final List<AgentHit> renderedAgents = new ArrayList<>();
    private final List<ThoughtHit> renderedThoughts = new ArrayList<>();
    private final List<SessionHit> renderedSessions = new ArrayList<>();
    private List<AcpChatPort.Agent> agentChoices = List.of();
    private boolean agentPickerOpen;
    private AcpSessionHistory history;
    private int historyRow = -1;
    private int selectedAgent;
    private Rect lastArea = Rect.ZERO;
    private int activeIndex = -1;
    private int sessionSequence;
    private int scrollOffset;
    private int permissionChoiceIndex;
    private int actionIndex = -1;
    private ThoughtBlock actionThought;
    private int promptRow = -1;
    private int commandSelection;
    private boolean commandPopupDismissed;
    private int permissionStartRow = -1;
    private List<Integer> permissionChoiceByVisibleRow = List.of();
    private String input = "";
    private String notice = "";
    private volatile Consumer<Buffer> renderObserver;
    private volatile Duration permissionTimeout = DEFAULT_PERMISSION_TIMEOUT;

    /** Standalone construction for registry tests without an ACP service. */
    public AcpAgentsToolWindow(Provider<ShellThemes> themes) {
        this(themes, null, new UiWorkQueue());
    }

    @Inject
    public AcpAgentsToolWindow(Provider<ShellThemes> themes, AcpChatPort chat, UiWorkQueue uiWork) {
        this(themes, chat, uiWork, FileIcons.resolve().mode());
    }

    AcpAgentsToolWindow(Provider<ShellThemes> themes, AcpChatPort chat, UiWorkQueue uiWork, IconMode iconMode) {
        this.themes = themes;
        this.chat = chat;
        this.uiWork = uiWork;
        this.iconMode = iconMode;
    }

    private ShellThemes activeThemes() {
        return themes.get();
    }

    void observeRenderedBuffer(Consumer<Buffer> observer) {
        renderObserver = observer;
    }

    void permissionTimeout(Duration timeout) {
        permissionTimeout = timeout;
    }

    @Override public String id() { return "acp.agents"; }
    @Override public String title() { return "ACP Agents"; }
    @Override public char shortcut() { return '8'; }
    @Override public int ordinal() { return 3; }
    @Override public String icon() { return CHAT_GLYPH; }
    @Override public Anchor anchor() { return Anchor.RIGHT; }
    @Override public boolean capturesInput() { return chat != null; }

    @Override
    public String actionForKey(KeyEvent event) {
        if (history != null) {
            if (Keys.is(event, KeyCode.ENTER)) return ACP_HISTORY_OPEN;
            if (Keys.is(event, KeyCode.ESCAPE)) return ACP_CLOSE;
        }
        if (agentPickerOpen) {
            if (Keys.is(event, KeyCode.ENTER)) return ACP_NEW;
            if (Keys.is(event, KeyCode.ESCAPE)) return ACP_CLOSE;
        }
        if (event.hasCtrl() && event.isCharIgnoreCase('n')) return ACP_NEW;
        if (event.hasCtrl() && event.isCharIgnoreCase('w')) return ACP_CLOSE;
        if (event.hasCtrl() && event.isCharIgnoreCase('o')) return ACP_HISTORY;
        ChatSession active = activeSession();
        if (event.hasCtrl() && event.isCharIgnoreCase('r') && active != null) {
            actionThought = active.latestThought();
            return ACP_THOUGHT_TOGGLE;
        }
        if (active != null && active.permission != null) {
            if (Keys.is(event, KeyCode.ENTER)) {
                actionIndex = permissionChoiceIndex;
                return ACP_PERMISSION;
            }
            if (event.isTyping() && event.codePoint() >= '0' && event.codePoint() <= '9') {
                int options = active.permission.request.options().size();
                int choice = event.codePoint() == '0' ? options : event.codePoint() - '1';
                if (choice > options) return null;
                actionIndex = choice;
                return ACP_PERMISSION;
            }
            return null;
        }
        if (commandPopupOpen(active)) {
            if (Keys.is(event, KeyCode.ESCAPE)) return ACP_COMMAND_DISMISS;
            if (!event.hasShift() && (Keys.is(event, KeyCode.ENTER) || Keys.is(event, KeyCode.TAB))) return ACP_COMMAND_COMPLETE;
        }
        if (Keys.is(event, KeyCode.TAB) && event.hasShift() && canCycleMode(active)) return ACP_MODE_CYCLE;
        if (Keys.is(event, KeyCode.ENTER)) {
            if (event.hasShift() && active != null && !active.prompting) return null;
            return active == null ? ACP_NEW : active.prompting ? ACP_CANCEL : ACP_SEND;
        }
        if (event.hasCtrl() && event.isCharIgnoreCase('c') && active != null && active.prompting) return ACP_CANCEL;
        return null;
    }

    @Override
    public boolean handleKey(KeyEvent event) {
        if (history != null) {
            if (Keys.is(event, KeyCode.UP)) {
                history.moveSelection(-1);
                return true;
            }
            if (Keys.is(event, KeyCode.DOWN)) {
                history.moveSelection(1);
                return true;
            }
            return false;
        }
        if (agentPickerOpen) {
            if (Keys.is(event, KeyCode.UP)) {
                selectedAgent = Math.max(0, selectedAgent - 1);
                notice = "";
                return true;
            }
            if (Keys.is(event, KeyCode.DOWN)) {
                selectedAgent = Math.min(agentChoices.size() - 1, selectedAgent + 1);
                notice = "";
                return true;
            }
            return false;
        }
        if (Keys.is(event, KeyCode.PAGE_UP)) {
            scrollOffset = Math.max(0, scrollOffset + 8);
            return true;
        }
        if (Keys.is(event, KeyCode.PAGE_DOWN)) {
            scrollOffset = Math.max(0, scrollOffset - 8);
            return true;
        }
        ChatSession active = activeSession();
        if (active != null && active.permission != null) {
            if (Keys.is(event, KeyCode.UP)) {
                permissionChoiceIndex = Math.max(0, permissionChoiceIndex - 1);
                return true;
            }
            if (Keys.is(event, KeyCode.DOWN)) {
                permissionChoiceIndex = Math.min(active.permission.request.options().size(), permissionChoiceIndex + 1);
                return true;
            }
            return false;
        }
        if (commandPopupOpen(active)) {
            if (Keys.is(event, KeyCode.UP)) {
                commandSelection = Math.max(0, commandSelection - 1);
                return true;
            }
            if (Keys.is(event, KeyCode.DOWN)) {
                commandSelection = Math.min(commandMatches(active).size() - 1, commandSelection + 1);
                return true;
            }
        }
        if (active != null && !active.prompting) {
            if (Keys.is(event, KeyCode.BACKSPACE)) {
                if (!input.isEmpty()) {
                    int end = input.offsetByCodePoints(input.length(), -1);
                    input = input.substring(0, end);
                    resetCommandPopup();
                }
                return true;
            }
            if (Keys.is(event, KeyCode.ENTER) && event.hasShift()) {
                input = appendPrompt(input, "\n");
                return true;
            }
            if (event.isTyping()) {
                input = appendPrompt(input, new String(Character.toChars(event.codePoint())));
                resetCommandPopup();
                return true;
            }
        }
        return false;
    }

    private static String appendPrompt(String current, String addition) {
        return current.length() + addition.length() > MAX_PROMPT_CHARS ? current : current + addition;
    }

    @Override
    public String actionForMouse(MouseEvent event) {
        if (!event.isClick() || !event.isLeftButton() || !inside(lastArea, event.x(), event.y())) return null;
        int y = event.y() - lastArea.y();
        int x = event.x() - lastArea.x();
        if (history != null) {
            for (SessionHit hit : renderedSessions) {
                if (event.y() == hit.row()) {
                    history.select(hit.index());
                    return ACP_HISTORY_OPEN;
                }
            }
            return null;
        }
        if (agentPickerOpen) {
            for (AgentHit hit : renderedAgents) {
                if (event.y() == hit.row()) {
                    selectedAgent = hit.index();
                    return ACP_NEW;
                }
            }
            if (event.y() == historyRow) return ACP_HISTORY;
            return null;
        }
        if (y == TAB_ROW) {
            for (TabHit tab : renderedTabs) {
                if (event.x() >= tab.start() && event.x() < tab.end()) {
                    actionIndex = tab.index();
                    return ACP_SELECT_TAB;
                }
            }
            if (x >= Math.max(1, lastArea.width() - 10)) return ACP_CLOSE;
            if (x >= Math.max(1, lastArea.width() - 20)) return ACP_NEW;
        }
        for (ThoughtHit hit : renderedThoughts) {
            if (y == hit.row()) {
                actionThought = hit.block();
                return ACP_THOUGHT_TOGGLE;
            }
        }
        if (y == promptRow && x >= Math.max(1, lastArea.width() - 12)) return ACP_SEND;
        int permissionRow = y - permissionStartRow;
        if (permissionStartRow >= 0 && permissionRow >= 0
                && permissionRow < permissionChoiceByVisibleRow.size()) {
            int choice = permissionChoiceByVisibleRow.get(permissionRow);
            if (choice >= 0) {
                actionIndex = choice;
                return ACP_PERMISSION;
            }
        }
        return null;
    }

    @Override
    public boolean performAction(String actionId, KeyEvent event) {
        if (ACP_NEW.equals(actionId)) {
            openSession();
            return true;
        }
        if (ACP_HISTORY.equals(actionId)) {
            openHistory();
            return true;
        }
        if (ACP_HISTORY_OPEN.equals(actionId)) {
            reopenSelectedSession();
            return true;
        }
        if (ACP_CLOSE.equals(actionId)) {
            if (history != null) {
                history = null;
                notice = "";
                return true;
            }
            if (agentPickerOpen) {
                agentPickerOpen = false;
                notice = "";
                return true;
            }
            closeActiveSession();
            return true;
        }
        if (ACP_SELECT_TAB.equals(actionId)) {
            if (actionIndex >= 0 && actionIndex < sessions.size()) {
                activeIndex = actionIndex;
                input = "";
                scrollOffset = 0;
                return true;
            }
            return false;
        }
        if (ACP_SEND.equals(actionId)) {
            if (activeSession() == null || activeSession().prompting) {
                cancelActiveTurn();
            } else sendPrompt();
            return true;
        }
        if (ACP_CANCEL.equals(actionId)) {
            cancelActiveTurn();
            return true;
        }
        if (ACP_PERMISSION.equals(actionId)) {
            choosePermission(actionIndex);
            return true;
        }
        if (ACP_THOUGHT_TOGGLE.equals(actionId)) {
            if (actionThought != null) actionThought.expanded = !actionThought.expanded;
            actionThought = null;
            return true;
        }
        if (ACP_COMMAND_COMPLETE.equals(actionId)) {
            completeCommand();
            return true;
        }
        if (ACP_COMMAND_DISMISS.equals(actionId)) {
            commandPopupDismissed = true;
            return true;
        }
        if (ACP_MODE_CYCLE.equals(actionId)) {
            cycleMode();
            return true;
        }
        return false;
    }

    @Override
    public boolean shouldHandleKeyBeforeShell(KeyEvent event) {
        return actionForKey(event) != null;
    }

    @Override
    public void render(Frame frame, Rect area) {
        try {
            renderContent(frame, area);
        } finally {
            Consumer<Buffer> observer = renderObserver;
            if (observer != null) observer.accept(frame.buffer());
        }
    }

    private void renderContent(Frame frame, Rect area) {
        uiWork.drain();
        lastArea = area;
        renderedTabs.clear();
        renderedAgents.clear();
        renderedThoughts.clear();
        renderedSessions.clear();
        historyRow = -1;
        permissionStartRow = -1;
        permissionChoiceByVisibleRow = List.of();
        promptRow = Math.max(TRANSCRIPT_TOP, area.height() - 1);
        ShellThemes active = activeThemes();
        Style bodyStyle = active.resolver("tool-window").toStyle();
        frame.renderWidget(Paragraph.builder().text(Text.from(" ")).style(bodyStyle).build(), area);
        if (area.width() < 8 || area.height() < 3) return;
        renderTabs(frame, area, active);
        if (history != null) {
            renderSessionHistory(frame, area, history, active);
            return;
        }
        if (agentPickerOpen) {
            renderAgentPicker(frame, area);
            return;
        }
        ChatSession session = activeSession();
        if (session == null) {
            renderEmpty(frame, area, active);
            return;
        }
        renderTranscript(frame, area, session, active);
        renderPermission(frame, area, session, active);
        renderCommandPopup(frame, area, session, active);
        renderPrompt(frame, area, session, active);
    }

    private void renderTabs(Frame frame, Rect area, ShellThemes active) {
        List<Span> spans = new ArrayList<>();
        int x = area.x() + 1;
        for (int index = 0; index < sessions.size(); index++) {
            String label = (index == activeIndex ? "[ " : "  ") + sessions.get(index).title
                    + (index == activeIndex ? " ] " : "   ");
            spans.add(Span.styled(label, index == activeIndex ? active.resolver("tool-window-title").toStyle()
                    : active.resolver("tool-window").toStyle()));
            int width = label.length();
            renderedTabs.add(new TabHit(index, x, x + width));
            x += width;
        }
        String mode = modeLabel(activeSession());
        if (!mode.isEmpty()) {
            spans.add(Span.styled(mode + "   ", active.resolver("tool-window-title").toStyle()));
            x += mode.length() + 3;
        }
        String actions = "+ New    x Close";
        int actionX = area.x() + Math.max(1, area.width() - actions.length() - 1);
        if (sessions.isEmpty()) actionX = area.x() + 1;
        if (actionX >= x) spans.add(Span.styled(actions, active.resolver("tool-window-title").toStyle()));
        frame.renderWidget(Paragraph.builder().text(Text.from(Line.from(spans))).style(active.resolver("tool-window").toStyle()).build(),
                new Rect(area.x() + CONTENT_INSET, area.y() + TAB_ROW, area.width() - 2 * CONTENT_INSET, 1));
    }

    private void renderEmpty(Frame frame, Rect area, ShellThemes active) {
        List<String> lines = new ArrayList<>();
        if (notice.isBlank()) {
            if (chat == null || !chat.isConfigured()) {
                lines.add("No ACP agent is ready.");
                lines.add("Press Enter to choose an agent and see its status.");
            } else {
                lines.add("Start an ACP session with [Ctrl+N] or click New.");
                lines.add("Each session runs the configured stdio agent through the ACP SDK.");
            }
        } else {
            lines.add(notice);
        }
        frame.renderWidget(Paragraph.builder().text(Text.from(String.join("\n", lines))).overflow(Overflow.WRAP_WORD).build(),
                new Rect(area.x() + CONTENT_INSET, area.y() + TRANSCRIPT_TOP + 1,
                        area.width() - 2 * CONTENT_INSET, Math.max(1, promptRow - TRANSCRIPT_TOP - 1)));
    }

    private void renderAgentPicker(Frame frame, Rect area) {
        List<String> lines = new ArrayList<>();
        lines.add("Choose an agent [Enter] [Esc]");
        int availableRows = Math.max(1, area.height() - 5);
        int first = Math.max(0, selectedAgent - availableRows + 1);
        for (int index = first; index < Math.min(agentChoices.size(), first + availableRows); index++) {
            AcpChatPort.Agent agent = agentChoices.get(index);
            lines.add((index == selectedAgent ? "> " : "  ") + plainText(agent.name())
                    + (agent.available() ? " (ready)" : " (unavailable)"));
            renderedAgents.add(new AgentHit(index, area.y() + TRANSCRIPT_TOP + lines.size() - 1));
        }
        historyRow = area.y() + TRANSCRIPT_TOP + lines.size();
        lines.add("  Earlier sessions [Ctrl+O]");
        AcpChatPort.Agent selected = agentChoices.get(selectedAgent);
        frame.renderWidget(Paragraph.builder().text(Text.from(String.join("\n", lines))).build(),
                new Rect(area.x() + CONTENT_INSET, area.y() + TRANSCRIPT_TOP,
                        area.width() - 2 * CONTENT_INSET, area.height() - TRANSCRIPT_TOP));
        int detailsY = area.y() + TRANSCRIPT_TOP + lines.size();
        frame.renderWidget(Paragraph.builder().text(Text.from(plainText(notice.isBlank() ? selected.reason() : notice)))
                        .overflow(Overflow.WRAP_WORD).build(),
                new Rect(area.x() + CONTENT_INSET, detailsY, area.width() - 2 * CONTENT_INSET,
                        Math.max(0, area.bottom() - detailsY)));
    }

    private void renderSessionHistory(Frame frame, Rect area, AcpSessionHistory view, ShellThemes active) {
        List<String> lines = new ArrayList<>();
        lines.add("Earlier sessions: " + view.agentName() + " [Enter] Reopen [Esc] Back");
        switch (view.state()) {
            case LOADING -> lines.add("Loading earlier sessions…");
            case UNAVAILABLE -> lines.add("Earlier sessions are unavailable: " + plainText(view.message()));
            case FAILED -> lines.add("Could not list earlier sessions: " + plainText(view.message()));
            case READY -> {
                if (!view.notice().isBlank()) lines.add(plainText(view.notice()));
                if (view.sessions().isEmpty()) {
                    lines.add("This agent has no earlier sessions for this project.");
                } else {
                    appendSessionRows(lines, view, area);
                }
            }
        }
        Overflow overflow = view.state() == AcpSessionHistory.State.READY ? Overflow.CLIP : Overflow.WRAP_WORD;
        frame.renderWidget(Paragraph.builder().text(Text.from(String.join("\n", lines))).overflow(overflow).build(),
                new Rect(area.x() + CONTENT_INSET, area.y() + TRANSCRIPT_TOP,
                        area.width() - 2 * CONTENT_INSET, Math.max(0, area.bottom() - area.y() - TRANSCRIPT_TOP)));
    }

    private void appendSessionRows(List<String> lines, AcpSessionHistory view, Rect area) {
        int availableRows = Math.max(1, area.height() - 5);
        int first = Math.max(0, view.selected() - availableRows + 1);
        List<AcpChatPort.SessionSummary> sessionRows = view.sessions();
        for (int index = first; index < Math.min(sessionRows.size(), first + availableRows); index++) {
            lines.add((index == view.selected() ? "> " : "  ") + plainText(AcpSessionHistory.rowText(sessionRows.get(index))));
            renderedSessions.add(new SessionHit(index, area.y() + TRANSCRIPT_TOP + lines.size() - 1));
        }
    }

    private void renderTranscript(Frame frame, Rect area, ChatSession session, ShellThemes active) {
        int innerWidth = area.width() - 2 * CONTENT_INSET;
        int top = area.y() + TRANSCRIPT_TOP;
        int bottom = area.y() + promptRow;
        if (session.permission != null) bottom = Math.min(bottom, permissionRow(session) - 1);
        int height = Math.max(0, bottom - top);
        int used = 0;
        int skipped = 0;
        for (ChatBlock item : session.blocks) {
            if (item instanceof MarkdownBlock markdown) {
                MarkdownView view = MarkdownView.builder().source("**" + markdown.role + "**\n" + markdown.text)
                        .styleResolver(active.resolver("tool-window")).build();
                int blockHeight = Math.max(1, view.computeHeight(innerWidth));
                if (skipped < scrollOffset) {
                    int skip = Math.min(blockHeight, scrollOffset - skipped);
                    skipped += skip;
                    if (skip == blockHeight) continue;
                    view = MarkdownView.builder().source("**" + markdown.role + "**\n" + markdown.text)
                            .styleResolver(active.resolver("tool-window")).scroll(skip).build();
                    blockHeight -= skip;
                }
                if (used >= height) break;
                int visibleHeight = Math.min(blockHeight, height - used);
                frame.renderWidget(view, new Rect(area.x() + CONTENT_INSET, top + used, innerWidth, visibleHeight));
                used += blockHeight;
            } else if (item instanceof ToolBlock || item instanceof ThoughtBlock || item instanceof PlanBlock) {
                List<Line> lines = item instanceof ToolBlock tool ? toolLines(tool, active)
                        : item instanceof ThoughtBlock thought ? thoughtLines(thought, active)
                        : planLines((PlanBlock) item, active);
                int blockHeight = lines.size() + 1;
                boolean headerShown = true;
                if (skipped < scrollOffset) {
                    int skip = Math.min(blockHeight, scrollOffset - skipped);
                    skipped += skip;
                    if (skip == blockHeight) continue;
                    headerShown = skip == 0;
                    lines = lines.subList(skip, lines.size());
                    blockHeight -= skip;
                }
                if (used >= height) break;
                int visibleHeight = Math.min(lines.size(), height - used);
                if (visibleHeight > 0) {
                    frame.renderWidget(Paragraph.builder().text(Text.from(lines.subList(0, visibleHeight))).build(),
                            new Rect(area.x() + CONTENT_INSET, top + used, innerWidth, visibleHeight));
                }
                if (headerShown && visibleHeight > 0 && item instanceof ThoughtBlock thought) {
                    renderedThoughts.add(new ThoughtHit(TRANSCRIPT_TOP + used, thought));
                }
                used += blockHeight;
            } else if (item instanceof NoticeBlock status) {
                if (skipped++ < scrollOffset) continue;
                if (used >= height) break;
                frame.renderWidget(Paragraph.builder().text(Text.from(status.text)).style(active.resolver("tool-window-title").toStyle()).build(),
                        new Rect(area.x() + CONTENT_INSET, top + used++, innerWidth, 1));
            }
        }
        if (session.opening && session.blocks.isEmpty() && used < height) {
            frame.renderWidget(Paragraph.builder().text(Text.from("Opening session…"))
                    .style(active.resolver("tool-window-title").toStyle()).build(),
                    new Rect(area.x() + CONTENT_INSET, top + used, innerWidth, 1));
        }
        if (session.prompting && session.permission == null && used < height) {
            frame.renderWidget(Paragraph.builder().text(Text.from("Agent is responding… [Enter] cancel"))
                    .style(active.resolver("tool-window-title").toStyle()).build(),
                    new Rect(area.x() + CONTENT_INSET, top + used, innerWidth, 1));
        }
    }

    private static String toolHeading(ToolBlock tool) {
        String title = tool.title.isBlank() ? "Tool call" : tool.title;
        return Stream.of(title, tool.name, tool.status).filter(part -> !part.isBlank())
                .collect(Collectors.joining(" · ", "◆ ", ""));
    }

    private static List<Line> toolLines(ToolBlock tool, ShellThemes active) {
        List<Line> lines = new ArrayList<>();
        lines.add(Line.styled(toolHeading(tool), active.resolver("tool-window-title").toStyle()));
        if (!tool.diff.isBlank()) {
            String[] diffLines = tool.diff.split("\\R", -1);
            int limit = Math.min(diffLines.length, MAX_DIFF_LINES);
            for (int index = 0; index < limit; index++) {
                String diffLine = diffLines[index];
                String role = diffLine.startsWith("+") ? "editor-diff-added"
                        : diffLine.startsWith("-") ? "editor-diff-removed" : "editor-diff-title";
                lines.add(Line.styled(diffLine, active.resolver(role).toStyle()));
            }
            if (diffLines.length > limit) {
                lines.add(Line.styled("… " + (diffLines.length - limit) + " more diff lines", active.resolver("editor-diff-marker").toStyle()));
            }
        }
        return lines;
    }

    private List<Line> thoughtLines(ThoughtBlock thought, ShellThemes active) {
        boolean ascii = iconMode == IconMode.ASCII;
        Style dim = active.resolver("tool-window").toStyle().dim();
        List<Line> lines = new ArrayList<>();
        String marker = thought.expanded ? (ascii ? "v " : "▾ ") : (ascii ? "> " : "▸ ");
        lines.add(Line.styled(marker + "Thinking", dim));
        if (!thought.expanded) return lines;
        String[] body = thought.text.strip().split("\\R", -1);
        int limit = Math.min(body.length, MAX_THOUGHT_LINES);
        for (int index = 0; index < limit; index++) {
            lines.add(Line.styled("  " + body[index], dim));
        }
        if (body.length > limit) {
            lines.add(Line.styled("  … " + (body.length - limit) + " more thought lines", dim));
        }
        return lines;
    }

    private List<Line> planLines(PlanBlock plan, ShellThemes active) {
        Style title = active.resolver("tool-window-title").toStyle();
        Style body = active.resolver("tool-window").toStyle();
        Style done = body.dim();
        List<Line> lines = new ArrayList<>();
        lines.add(Line.styled("Plan", title));
        for (AcpChatPort.PlanEntry entry : plan.entries) {
            Style style = switch (entry.status()) {
                case "completed" -> done;
                case "in_progress" -> title;
                default -> body;
            };
            lines.add(Line.styled(planGlyph(entry.status()) + " " + entry.content(), style));
        }
        return lines;
    }

    private String planGlyph(String status) {
        boolean ascii = iconMode == IconMode.ASCII;
        return switch (status) {
            case "completed" -> ascii ? "[x]" : "☑";
            case "in_progress" -> ascii ? "[~]" : "◐";
            default -> ascii ? "[ ]" : "☐";
        };
    }

    private void renderPermission(Frame frame, Rect area, ChatSession session, ShellThemes active) {
        PendingPermission pending = session.permission;
        if (pending == null || promptRow <= TRANSCRIPT_TOP) return;
        int row = permissionRow(session);
        List<Line> lines = new ArrayList<>();
        List<Integer> choicesByLine = new ArrayList<>();
        lines.add(Line.styled("Permission required: " + pending.request.toolTitle(), active.resolver("tool-window-title").toStyle()));
        choicesByLine.add(-1);
        List<PermissionOption> options = pending.request.options();
        for (int index = 0; index < options.size(); index++) {
            String prefix = index == permissionChoiceIndex ? "› " : "  ";
            lines.add(Line.styled(prefix + "[" + (index + 1) + "] " + options.get(index).label(),
                    active.resolver(index == permissionChoiceIndex ? "tool-window-title" : "tool-window").toStyle()));
            choicesByLine.add(index);
        }
        String decline = permissionChoiceIndex == options.size() ? "› [0] Decline" : "  [0] Decline";
        lines.add(Line.styled(decline, active.resolver(permissionChoiceIndex == options.size() ? "editor-diff-removed" : "tool-window").toStyle()));
        choicesByLine.add(options.size());
        int maxRows = Math.max(1, Math.min(lines.size(), promptRow - TRANSCRIPT_TOP));
        if (lines.size() > maxRows) {
            int selectedLine = permissionChoiceIndex < options.size() ? permissionChoiceIndex + 1 : lines.size() - 1;
            if (maxRows == 1) {
                lines = List.of(lines.get(selectedLine));
                permissionChoiceByVisibleRow = List.of(choicesByLine.get(selectedLine));
            } else {
                int bodyRows = maxRows - 1;
                int firstBodyRow = Math.max(1, selectedLine - bodyRows / 2);
                firstBodyRow = Math.min(firstBodyRow, lines.size() - bodyRows);
                List<Line> visibleLines = new ArrayList<>(maxRows);
                List<Integer> visibleChoices = new ArrayList<>(maxRows);
                visibleLines.add(lines.getFirst());
                visibleChoices.add(-1);
                visibleLines.addAll(lines.subList(firstBodyRow, firstBodyRow + bodyRows));
                visibleChoices.addAll(choicesByLine.subList(firstBodyRow, firstBodyRow + bodyRows));
                lines = visibleLines;
                permissionChoiceByVisibleRow = List.copyOf(visibleChoices);
            }
        } else {
            permissionChoiceByVisibleRow = List.copyOf(choicesByLine);
        }
        permissionStartRow = row - area.y();
        frame.renderWidget(Paragraph.builder().text(Text.from(lines)).build(),
                new Rect(area.x() + CONTENT_INSET, row, area.width() - 2 * CONTENT_INSET, lines.size()));
    }

    private int permissionRow(ChatSession session) {
        int count = session.permission.request.options().size() + 2;
        return Math.max(lastArea.y() + TRANSCRIPT_TOP, lastArea.y() + promptRow - count - 1);
    }

    private void renderPrompt(Frame frame, Rect area, ChatSession session, ShellThemes active) {
        String action = session.prompting ? " [Enter] Cancel" : " [Enter] Send";
        int promptWidth = Math.max(1, area.width() - 16);
        String shown = input.length() <= promptWidth ? input : "…" + input.substring(input.length() - promptWidth + 1);
        String text = "> " + shown + action;
        frame.renderWidget(Paragraph.builder().text(Text.from(text)).style(active.resolver("tool-window").toStyle()).build(),
                new Rect(area.x() + CONTENT_INSET, area.y() + promptRow, area.width() - 2 * CONTENT_INSET, 1));
    }

    private void renderCommandPopup(Frame frame, Rect area, ChatSession session, ShellThemes active) {
        if (!commandPopupOpen(session)) return;
        List<AcpChatPort.Command> matches = commandMatches(session);
        int rows = Math.min(Math.min(matches.size(), MAX_COMMAND_ROWS), promptRow - TRANSCRIPT_TOP);
        if (rows <= 0) return;
        int selected = Math.min(commandSelection, matches.size() - 1);
        int first = Math.max(0, selected - rows + 1);
        List<Line> lines = new ArrayList<>(rows);
        for (int index = first; index < first + rows; index++) {
            AcpChatPort.Command command = matches.get(index);
            boolean current = index == selected;
            String hint = command.inputHint().isEmpty() ? "" : " " + command.inputHint();
            String description = command.description().isEmpty() ? "" : "  " + command.description();
            lines.add(Line.styled((current ? "› " : "  ") + "/" + command.name() + hint + description,
                    active.resolver(current ? "tool-window-title" : "tool-window").toStyle()));
        }
        frame.renderWidget(Paragraph.builder().text(Text.from(lines)).build(),
                new Rect(area.x() + CONTENT_INSET, area.y() + promptRow - rows, area.width() - 2 * CONTENT_INSET, rows));
    }

    private static boolean inside(Rect area, int x, int y) {
        return x >= area.x() && x < area.x() + area.width() && y >= area.y() && y < area.y() + area.height();
    }

    private List<AcpChatPort.Command> commandMatches(ChatSession session) {
        if (session == null || !input.startsWith("/")) return List.of();
        String prefix = input.substring(1).toLowerCase(Locale.ROOT);
        return session.commands.stream()
                .filter(command -> command.name().toLowerCase(Locale.ROOT).startsWith(prefix))
                .toList();
    }

    private boolean commandPopupOpen(ChatSession session) {
        return session != null && session.permission == null && !session.prompting && !commandPopupDismissed
                && !commandMatches(session).isEmpty();
    }

    private void resetCommandPopup() {
        commandSelection = 0;
        commandPopupDismissed = false;
    }

    private void completeCommand() {
        List<AcpChatPort.Command> matches = commandMatches(activeSession());
        if (matches.isEmpty()) return;
        input = "/" + matches.get(Math.min(commandSelection, matches.size() - 1)).name() + " ";
        resetCommandPopup();
    }

    private boolean canCycleMode(ChatSession session) {
        return session != null && !session.opening && session.modes.size() > 1;
    }

    private void cycleMode() {
        ChatSession session = activeSession();
        if (!canCycleMode(session)) return;
        String next = session.modes.get((session.modeIndex() + 1) % session.modes.size()).id();
        worker.submit(() -> {
            try {
                chat.setMode(session.id, next);
            } catch (RuntimeException failure) {
                String message = detail(failure);
                uiWork.execute(() -> session.addNotice("Could not change mode: " + message));
            }
        });
    }

    private static String modeLabel(ChatSession session) {
        if (session == null || session.modeIndex() < 0) return "";
        return "Mode: " + session.modes.get(session.modeIndex()).name();
    }

    private ChatSession activeSession() {
        return activeIndex < 0 || activeIndex >= sessions.size() ? null : sessions.get(activeIndex);
    }

    private void openSession() {
        if (chat == null) {
            notice = "No ACP agent service is available.";
            return;
        }
        if (!agentPickerOpen) {
            agentChoices = chat.agents();
            if (agentChoices.isEmpty()) {
                notice = "No ACP agent is available. Install a supported agent on the PATH and restart Vintelli (docs/acp-agents.md).";
                return;
            }
            selectedAgent = 0;
            if (agentChoices.size() > 1) {
                agentPickerOpen = true;
                notice = "";
                return;
            }
        }
        AcpChatPort.Agent agent = agentChoices.get(selectedAgent);
        if (!agent.available()) {
            notice = agent.reason();
            return;
        }
        agentPickerOpen = false;
        String title = agent.id().equals("configured") ? "Chat " + (++sessionSequence)
                : plainText(agent.name()) + " " + (++sessionSequence);
        ChatSession session = new ChatSession("opening-" + UUID.randomUUID(), title);
        sessions.add(session);
        activeIndex = sessions.size() - 1;
        input = "";
        notice = "";
        worker.submit(() -> {
            try {
                finishOpening(session, chat.openSession(agent.id(),
                        update -> uiWork.execute(() -> applyUpdate(session, update)),
                        request -> waitForPermission(session, request)));
            } catch (RuntimeException failure) {
                String message = detail(failure);
                uiWork.execute(() -> {
                    session.opening = false;
                    session.addNotice("Could not start ACP session: " + message);
                });
            }
        });
    }

    private void finishOpening(ChatSession session, String id) {
        boolean closeLateSession;
        synchronized (session) {
            session.id = id;
            session.opening = false;
            closeLateSession = session.closed && !session.closeScheduled;
            if (closeLateSession) session.closeScheduled = true;
        }
        if (closeLateSession) {
            chat.close(id);
        } else {
            uiWork.execute(() -> {
                if (!session.closed) session.addNotice("ACP session ready");
            });
        }
    }

    private void openHistory() {
        if (chat == null) {
            notice = "No ACP agent service is available.";
            return;
        }
        if (!agentPickerOpen) {
            agentChoices = chat.agents();
            if (agentChoices.isEmpty()) {
                notice = "No ACP agent is available. Install a supported agent on the PATH and restart Vintelli (docs/acp-agents.md).";
                return;
            }
            selectedAgent = 0;
        }
        agentPickerOpen = true;
        notice = "";
        AcpChatPort.Agent agent = agentChoices.get(selectedAgent);
        AcpSessionHistory view = new AcpSessionHistory(agent.id(), plainText(agent.name()));
        history = view;
        if (!agent.available()) {
            view.unavailable(agent.reason());
            return;
        }
        worker.submit(() -> {
            try {
                List<AcpChatPort.SessionSummary> listed = chat.listSessions(agent.id());
                uiWork.execute(() -> view.ready(listed));
            } catch (UnsupportedAcpSessionException unsupported) {
                String reason = detail(unsupported);
                uiWork.execute(() -> view.unavailable(reason));
            } catch (RuntimeException failure) {
                String message = detail(failure);
                uiWork.execute(() -> view.failed(message));
            }
        });
    }

    private void reopenSelectedSession() {
        AcpSessionHistory view = history;
        if (view == null || !view.canOpen()) return;
        AcpChatPort.SessionSummary stored = view.selectedSession();
        String agentId = view.agentId();
        ChatSession session = new ChatSession("opening-" + UUID.randomUUID(), AcpSessionHistory.tabTitle(stored));
        sessions.add(session);
        activeIndex = sessions.size() - 1;
        history = null;
        agentPickerOpen = false;
        input = "";
        notice = "";
        worker.submit(() -> {
            try {
                finishOpening(session, chat.loadSession(agentId, stored.remoteId(),
                        update -> uiWork.execute(() -> applyUpdate(session, update)),
                        request -> waitForPermission(session, request)));
            } catch (RuntimeException failure) {
                String message = detail(failure);
                uiWork.execute(() -> abandonReopen(session, view, "Could not reopen ACP session: " + message));
            }
        });
    }

    private void abandonReopen(ChatSession session, AcpSessionHistory view, String message) {
        session.opening = false;
        int removed = sessions.indexOf(session);
        if (removed >= 0) {
            sessions.remove(removed);
            activeIndex = sessions.isEmpty() ? -1 : Math.min(activeIndex, sessions.size() - 1);
        }
        history = view;
        agentPickerOpen = true;
        view.openFailed(message);
    }

    private PermissionChoice waitForPermission(ChatSession session, PermissionRequest request) {
        CompletableFuture<PermissionChoice> answer = new CompletableFuture<>();
        PendingPermission pending = new PendingPermission(sanitized(request), answer);
        uiWork.execute(() -> {
            if (session.closed) {
                answer.complete(PermissionChoice.cancel());
            } else {
                session.offerPermission(pending);
                permissionChoiceIndex = 0;
            }
        });
        try {
            Duration timeout = permissionTimeout;
            return answer.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return PermissionChoice.cancel();
        } catch (TimeoutException unanswered) {
            uiWork.execute(() -> {
                if (session.expirePermission(pending)) {
                    session.addNotice("Permission request timed out and was declined: " + pending.request.toolTitle());
                    permissionChoiceIndex = 0;
                }
            });
            return PermissionChoice.cancel();
        } catch (ExecutionException failed) {
            return PermissionChoice.cancel();
        }
    }

    private static PermissionRequest sanitized(PermissionRequest request) {
        List<PermissionOption> options = request.options().stream()
                .map(option -> new PermissionOption(option.id(), plainText(option.label()))).toList();
        return new PermissionRequest(request.id(), plainText(request.toolTitle()), options);
    }

    /**
     * Replaces every terminal control character of agent-provided text, so a
     * hostile agent cannot smuggle escape sequences through the cell buffer.
     * Line feeds are kept for multi-line Markdown and diffs.
     */
    static String plainText(String text) {
        if (text == null || text.isEmpty()) return "";
        StringBuilder plain = new StringBuilder(text.length());
        text.codePoints().forEach(codePoint -> plain.appendCodePoint(
                codePoint != '\n' && Character.isISOControl(codePoint) ? ' ' : codePoint));
        return plain.toString();
    }

    private void sendPrompt() {
        ChatSession session = activeSession();
        String prompt = input.strip();
        if (session == null || session.opening || session.prompting || prompt.isBlank()) return;
        input = "";
        session.addMarkdown("You", prompt);
        session.prompting = true;
        scrollOffset = 0;
        worker.submit(() -> {
            try {
                chat.prompt(session.id, prompt);
            } catch (RuntimeException failure) {
                String message = detail(failure);
                uiWork.execute(() -> session.addNotice("Prompt failed: " + message));
            } finally {
                uiWork.execute(() -> {
                    session.prompting = false;
                    session.cancelPermissions();
                });
            }
        });
    }

    private void cancelActiveTurn() {
        ChatSession session = activeSession();
        if (session == null || !session.prompting || session.opening) return;
        session.addNotice("Cancellation requested");
        if (session.cancelPermissions()) permissionChoiceIndex = 0;
        worker.submit(() -> {
            try {
                chat.cancel(session.id);
            } catch (RuntimeException failure) {
                String message = detail(failure);
                uiWork.execute(() -> session.addNotice("Could not cancel turn: " + message));
            }
        });
    }

    private void choosePermission(int index) {
        ChatSession session = activeSession();
        if (session == null || session.permission == null) return;
        PermissionRequest request = session.permission.request;
        if (index >= 0 && index < request.options().size()) {
            PermissionOption option = request.options().get(index);
            session.resolvePermission(PermissionChoice.select(option.id()));
            session.addNotice("Permission selected: " + option.label());
        } else if (index == request.options().size()) {
            session.resolvePermission(PermissionChoice.cancel());
            session.addNotice("Permission declined");
        } else {
            return;
        }
        permissionChoiceIndex = 0;
    }

    private void closeActiveSession() {
        ChatSession session = activeSession();
        if (session == null) return;
        session.closed = true;
        session.cancelPermissions();
        boolean promptInFlight = session.prompting;
        sessions.remove(activeIndex);
        activeIndex = sessions.isEmpty() ? -1 : Math.min(activeIndex, sessions.size() - 1);
        input = "";
        String id;
        synchronized (session) {
            if (session.opening || session.closeScheduled) return;
            session.closeScheduled = true;
            id = session.id;
        }
        worker.submit(() -> {
            try {
                if (promptInFlight) chat.cancel(id);
                chat.close(id);
            } catch (RuntimeException failure) {
                String message = detail(failure);
                uiWork.execute(() -> notice = "Could not close ACP session: " + message);
            }
        });
    }

    private void applyUpdate(ChatSession session, Update update) {
        if (session.closed) return;
        if (update instanceof AcpChatPort.Message message) {
            session.addMarkdown("Agent", message.text());
        } else if (update instanceof AcpChatPort.UserMessage prompt) {
            session.addMarkdown("You", prompt.text());
        } else if (update instanceof AcpChatPort.Thought thought) {
            session.addThought(thought.text());
        } else if (update instanceof AcpChatPort.Plan plan) {
            session.updatePlan(plan.entries());
        } else if (update instanceof AcpChatPort.AvailableCommands commands) {
            session.updateCommands(commands.commands());
        } else if (update instanceof AcpChatPort.AvailableModes modes) {
            session.updateModes(modes.modes());
        } else if (update instanceof AcpChatPort.CurrentMode mode) {
            session.currentModeId = plainText(mode.modeId());
        } else if (update instanceof ToolCall toolCall) {
            session.updateTool(toolCall);
        } else if (update instanceof AcpChatPort.TurnStopped stopped) {
            session.addNotice("Turn stopped: " + stopped.reason());
        } else if (update instanceof AcpChatPort.Failure failure) {
            session.addNotice("Agent error: " + failure.message());
        }
    }

    private static String detail(RuntimeException failure) {
        String message = failure.getMessage();
        return message == null || message.isBlank() ? failure.getClass().getSimpleName() : message;
    }

    @PreDestroy
    void shutdown() {
        for (ChatSession session : List.copyOf(sessions)) {
            session.closed = true;
            session.cancelPermissions();
        }
        worker.shutdownNow();
    }

    private static final class ChatSession {
        private volatile String id;
        private final String title;
        private final List<ChatBlock> blocks = new ArrayList<>();
        private final Map<String, ToolBlock> tools = new HashMap<>();
        private PlanBlock plan;
        private List<AcpChatPort.Command> commands = List.of();
        private List<AcpChatPort.Mode> modes = List.of();
        private volatile String currentModeId = "";
        private volatile PendingPermission permission;
        private final Deque<PendingPermission> queuedPermissions = new ArrayDeque<>();
        private volatile boolean opening = true;
        private boolean closeScheduled;
        private boolean prompting;
        private volatile boolean closed;

        private ChatSession(String id, String title) {
            this.id = id;
            this.title = title;
        }

        private synchronized void offerPermission(PendingPermission pending) {
            if (permission == null) {
                permission = pending;
            } else {
                queuedPermissions.add(pending);
            }
        }

        private synchronized void resolvePermission(PermissionChoice choice) {
            PendingPermission resolved = permission;
            permission = queuedPermissions.poll();
            if (resolved != null) resolved.answer.complete(choice);
        }

        private synchronized boolean expirePermission(PendingPermission pending) {
            if (!pending.answer.complete(PermissionChoice.cancel())) return false;
            if (permission == pending) {
                permission = queuedPermissions.poll();
            } else {
                queuedPermissions.remove(pending);
            }
            return true;
        }

        private synchronized boolean cancelPermissions() {
            boolean hadPending = permission != null || !queuedPermissions.isEmpty();
            if (permission != null) permission.answer.complete(PermissionChoice.cancel());
            queuedPermissions.forEach(queued -> queued.answer.complete(PermissionChoice.cancel()));
            queuedPermissions.clear();
            permission = null;
            return hadPending;
        }

        private void addMarkdown(String role, String rawText) {
            String text = plainText(rawText);
            if (text.isEmpty()) return;
            if (role.equals("Agent") && !blocks.isEmpty() && blocks.getLast() instanceof MarkdownBlock last
                    && last.role.equals(role)) {
                last.text += text;
            } else {
                blocks.add(new MarkdownBlock(role, text));
            }
            trim();
        }

        private void addThought(String rawText) {
            String text = plainText(rawText);
            if (text.isEmpty()) return;
            if (!blocks.isEmpty() && blocks.getLast() instanceof ThoughtBlock last) {
                last.text += text;
            } else {
                blocks.add(new ThoughtBlock(text));
            }
            trim();
        }

        private void updatePlan(List<AcpChatPort.PlanEntry> entries) {
            List<AcpChatPort.PlanEntry> sanitized = entries.stream()
                    .map(entry -> new AcpChatPort.PlanEntry(plainText(entry.content()), plainText(entry.status()),
                            plainText(entry.priority())))
                    .toList();
            if (plan == null) {
                plan = new PlanBlock();
                blocks.add(plan);
            }
            plan.entries = sanitized;
            trim();
        }

        private void updateCommands(List<AcpChatPort.Command> sourceCommands) {
            commands = sourceCommands.stream()
                    .map(command -> new AcpChatPort.Command(plainText(command.name()), plainText(command.description()),
                            plainText(command.inputHint())))
                    .toList();
        }

        private void updateModes(List<AcpChatPort.Mode> sourceModes) {
            modes = sourceModes.stream()
                    .map(mode -> new AcpChatPort.Mode(plainText(mode.id()), plainText(mode.name()),
                            plainText(mode.description())))
                    .toList();
        }

        private int modeIndex() {
            for (int index = 0; index < modes.size(); index++) {
                if (modes.get(index).id().equals(currentModeId)) return index;
            }
            return -1;
        }

        private ThoughtBlock latestThought() {
            for (int index = blocks.size() - 1; index >= 0; index--) {
                if (blocks.get(index) instanceof ThoughtBlock thought) return thought;
            }
            return null;
        }

        private void addNotice(String text) {
            blocks.add(new NoticeBlock(plainText(text)));
            trim();
        }

        private void updateTool(ToolCall update) {
            ToolBlock tool = tools.get(update.id());
            if (tool == null) {
                tool = new ToolBlock(plainText(update.title()), plainText(update.name()), plainText(update.status()),
                        plainText(update.diff()));
                tools.put(update.id(), tool);
                blocks.add(tool);
            } else {
                if (!update.title().isBlank()) tool.title = plainText(update.title());
                if (!update.name().isBlank()) tool.name = plainText(update.name());
                if (!update.status().isBlank()) tool.status = plainText(update.status());
                if (!update.diff().isBlank()) tool.diff = plainText(update.diff());
            }
            trim();
        }

        private void trim() {
            while (blocks.size() > MAX_BLOCKS) {
                ChatBlock removed = blocks.removeFirst();
                if (removed instanceof ToolBlock tool) tools.values().remove(tool);
                if (removed == plan) plan = null;
            }
        }
    }

    private sealed interface ChatBlock permits MarkdownBlock, ToolBlock, NoticeBlock, ThoughtBlock, PlanBlock {
    }

    private static final class ThoughtBlock implements ChatBlock {
        private String text;
        private boolean expanded;
        private ThoughtBlock(String text) { this.text = text; }
    }

    private static final class PlanBlock implements ChatBlock {
        private List<AcpChatPort.PlanEntry> entries = List.of();
    }

    private static final class MarkdownBlock implements ChatBlock {
        private final String role;
        private String text;
        private MarkdownBlock(String role, String text) { this.role = role; this.text = text; }
    }

    private static final class ToolBlock implements ChatBlock {
        private String title;
        private String name;
        private String status;
        private String diff;
        private ToolBlock(String title, String name, String status, String diff) {
            this.title = title; this.name = name; this.status = status; this.diff = diff;
        }
    }

    private record NoticeBlock(String text) implements ChatBlock { }
    private record PendingPermission(PermissionRequest request, CompletableFuture<PermissionChoice> answer) { }
    private record TabHit(int index, int start, int end) { }
    private record AgentHit(int index, int row) { }
    private record SessionHit(int index, int row) { }
    private record ThoughtHit(int row, ThoughtBlock block) { }
}
