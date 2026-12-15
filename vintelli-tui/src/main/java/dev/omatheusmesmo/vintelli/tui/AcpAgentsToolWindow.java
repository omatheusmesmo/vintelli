package dev.omatheusmesmo.vintelli.tui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.AgentFileChange;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.ContextAttachment;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.PermissionChoice;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.PermissionOption;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.PermissionRequest;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.ToolCall;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.RevertOutcome;
import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.Update;
import dev.omatheusmesmo.vintelli.api.acp.UnsupportedAcpSessionException;
import dev.omatheusmesmo.vintelli.tui.editor.BuiltinEditor;
import dev.omatheusmesmo.vintelli.tui.editor.DiffModel;
import dev.omatheusmesmo.vintelli.tui.icons.FileIcons;
import dev.omatheusmesmo.vintelli.tui.icons.IconMode;
import dev.omatheusmesmo.vintelli.api.search.ProjectSearch;
import dev.omatheusmesmo.vintelli.api.search.ProjectSearch.FileMatch;
import dev.omatheusmesmo.vintelli.tui.keymap.KeyActions;
import dev.omatheusmesmo.vintelli.tui.search.ProjectSearchModel;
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
    private static final String ACP_CHANGES_TOGGLE = "acp.chat.changes-toggle";
    private static final String ACP_CHANGES_BLUR = "acp.chat.changes-blur";
    private static final String ACP_CHANGE_OPEN = "acp.chat.change-open";
    private static final String ACP_CHANGE_KEEP = "acp.chat.change-keep";
    private static final String ACP_CHANGE_REVERT = "acp.chat.change-revert";
    private static final String ACP_CHANGES_REVERT_ALL = "acp.chat.changes-revert-all";
    private static final String ACP_TURN_REVERT = "acp.chat.turn-revert";
    private static final String ACP_REVERT_CONFIRM = "acp.chat.revert-confirm";
    private static final String ACP_REVERT_CANCEL = "acp.chat.revert-cancel";
    private static final String ACP_TOOL_DIFF = "acp.chat.tool-diff";
    private static final int CHANGE_ROWS_SHOWN = 3;
    private static final String BEFORE_AGENT = "Before agent";
    private static final String ACP_FILE_ATTACH = "acp.chat.file-attach";
    private static final String ACP_FILE_DISMISS = "acp.chat.file-dismiss";
    private static final String ACP_INPUT_ID = "acp-input";
    private static final int INPUT_BOX_ROWS = 3;
    private static final int ROWS_BELOW_PROMPT = 2;
    private static final String INPUT_PREFIX = "> ";
    private static final String NEWLINE_MARK = "↵";

    private final Provider<ShellThemes> themes;
    private final AcpChatPort chat;
    private final UiWorkQueue uiWork;
    private final IconMode iconMode;
    private final BuiltinEditor editor;
    private final ExecutorService worker = Executors.newVirtualThreadPerTaskExecutor();
    private final ProjectSearchModel fileMatches;
    private final List<ContextAttachment> pendingAttachments = new ArrayList<>();
    private final List<ChatSession> sessions = new ArrayList<>();
    private final List<TabHit> renderedTabs = new ArrayList<>();
    private final List<AgentHit> renderedAgents = new ArrayList<>();
    private final List<ThoughtHit> renderedThoughts = new ArrayList<>();
    private final List<SessionHit> renderedSessions = new ArrayList<>();
    private final List<ChangeHit> renderedChanges = new ArrayList<>();
    private final List<ToolHit> renderedTools = new ArrayList<>();
    private List<ChangeRow> changeRows = List.of();
    private boolean changesOpen;
    private boolean changesFocused;
    private int changeSelection;
    private PendingRevert pendingRevert;
    private String actionToolId = "";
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
    private int inputTop = -1;
    private boolean fileCompletionDismissed;
    private volatile Consumer<Buffer> renderObserver;
    private volatile Duration permissionTimeout = DEFAULT_PERMISSION_TIMEOUT;

    /** Standalone construction for registry tests without an ACP service. */
    public AcpAgentsToolWindow(Provider<ShellThemes> themes) {
        this(themes, null, new UiWorkQueue());
    }

    public AcpAgentsToolWindow(Provider<ShellThemes> themes, AcpChatPort chat, UiWorkQueue uiWork) {
        this(themes, chat, uiWork, null, null, FileIcons.resolve().mode());
    }

    @Inject
    public AcpAgentsToolWindow(Provider<ShellThemes> themes, AcpChatPort chat, UiWorkQueue uiWork,
            BuiltinEditor editor, ProjectSearch projectSearch) {
        this(themes, chat, uiWork, editor, projectSearch, FileIcons.resolve().mode());
    }

    public AcpAgentsToolWindow(Provider<ShellThemes> themes, AcpChatPort chat, UiWorkQueue uiWork,
            BuiltinEditor editor) {
        this(themes, chat, uiWork, editor, null, FileIcons.resolve().mode());
    }

    public AcpAgentsToolWindow(Provider<ShellThemes> themes, AcpChatPort chat, UiWorkQueue uiWork,
            ProjectSearch projectSearch) {
        this(themes, chat, uiWork, null, projectSearch, FileIcons.resolve().mode());
    }

    AcpAgentsToolWindow(Provider<ShellThemes> themes, AcpChatPort chat, UiWorkQueue uiWork, IconMode iconMode) {
        this(themes, chat, uiWork, null, null, iconMode);
    }

    AcpAgentsToolWindow(Provider<ShellThemes> themes, AcpChatPort chat, UiWorkQueue uiWork, BuiltinEditor editor,
            IconMode iconMode) {
        this(themes, chat, uiWork, editor, null, iconMode);
    }

    AcpAgentsToolWindow(Provider<ShellThemes> themes, AcpChatPort chat, UiWorkQueue uiWork,
            ProjectSearch projectSearch, IconMode iconMode) {
        this(themes, chat, uiWork, null, projectSearch, iconMode);
    }

    AcpAgentsToolWindow(Provider<ShellThemes> themes, AcpChatPort chat, UiWorkQueue uiWork, BuiltinEditor editor,
            ProjectSearch projectSearch, IconMode iconMode) {
        this.themes = themes;
        this.chat = chat;
        this.uiWork = uiWork;
        this.editor = editor;
        this.iconMode = iconMode;
        this.fileMatches = projectSearch == null ? null : new ProjectSearchModel(projectSearch);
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
    @Override public String headerTitle() {
        ChatSession session = activeSession();
        return session == null ? title() : session.agentName + " " + session.number + " · " + title();
    }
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
        if (pendingRevertFor(active)) {
            if (Keys.is(event, KeyCode.ENTER)) return ACP_REVERT_CONFIRM;
            if (Keys.is(event, KeyCode.ESCAPE)) return ACP_REVERT_CANCEL;
        }
        if (active != null && event.hasCtrl() && event.isCharIgnoreCase('l')) return ACP_CHANGES_TOGGLE;
        if (active != null && event.hasCtrl() && event.isCharIgnoreCase('d')) {
            actionToolId = latestChangedToolId(active);
            return ACP_TOOL_DIFF;
        }
        if (active != null && event.hasCtrl() && event.isCharIgnoreCase('k')) return ACP_CHANGE_KEEP;
        if (active != null && event.hasCtrl() && event.isCharIgnoreCase('u')) return ACP_CHANGE_REVERT;
        if (active != null && event.hasCtrl() && event.isCharIgnoreCase('e')) return ACP_CHANGES_REVERT_ALL;
        if (active != null && event.hasAlt() && event.isCharIgnoreCase('e')) return ACP_TURN_REVERT;
        if (changesVisible() && changesFocused) {
            if (Keys.is(event, KeyCode.ENTER)) return ACP_CHANGE_OPEN;
            if (Keys.is(event, KeyCode.ESCAPE)) return ACP_CHANGES_BLUR;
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
        if (fileCompletionOpen(active)) {
            if (Keys.is(event, KeyCode.ESCAPE)) return ACP_FILE_DISMISS;
            if (!event.hasShift() && fileMatches.selectedFile() != null
                    && (Keys.is(event, KeyCode.ENTER) || Keys.is(event, KeyCode.TAB))) return ACP_FILE_ATTACH;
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
        if (changesVisible() && changesFocused && !changeRows.isEmpty()) {
            if (Keys.is(event, KeyCode.UP)) {
                changeSelection = Math.max(0, changeSelection - 1);
                return true;
            }
            if (Keys.is(event, KeyCode.DOWN)) {
                changeSelection = Math.min(changeRows.size() - 1, changeSelection + 1);
                return true;
            }
        }
        if (fileCompletionOpen(active)) {
            if (Keys.is(event, KeyCode.UP)) {
                fileMatches.move(-1);
                return true;
            }
            if (Keys.is(event, KeyCode.DOWN)) {
                fileMatches.move(1);
                return true;
            }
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
                    fileCompletionDismissed = false;
                } else if (!active.attachments.isEmpty()) {
                    active.attachments.remove(active.attachments.size() - 1);
                }
                syncFileCompletion();
                return true;
            }
            if (Keys.is(event, KeyCode.ENTER) && event.hasShift()) {
                input = appendPrompt(input, "\n");
                return true;
            }
            if (event.isTyping()) {
                input = appendPrompt(input, new String(Character.toChars(event.codePoint())));
                resetCommandPopup();
                fileCompletionDismissed = false;
                syncFileCompletion();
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
        for (ChangeHit hit : renderedChanges) {
            if (y == hit.row()) {
                changeSelection = hit.index();
                return ACP_CHANGE_OPEN;
            }
        }
        for (ToolHit hit : renderedTools) {
            if (y == hit.row()) {
                actionToolId = hit.id();
                return ACP_TOOL_DIFF;
            }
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
                pendingAttachments.clear();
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
                refreshChanges();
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
        if (ACP_CHANGES_TOGGLE.equals(actionId)) {
            toggleChanges();
            return true;
        }
        if (ACP_CHANGES_BLUR.equals(actionId)) {
            changesFocused = false;
            return true;
        }
        if (ACP_CHANGE_OPEN.equals(actionId)) {
            selectedChange().ifPresent(this::openChangeDiff);
            return true;
        }
        if (ACP_CHANGE_KEEP.equals(actionId)) {
            keepSelectedChange();
            return true;
        }
        if (ACP_CHANGE_REVERT.equals(actionId)) {
            selectedChange().ifPresent(row -> revertChanges(List.of(row.change().path()), false));
            return true;
        }
        if (ACP_CHANGES_REVERT_ALL.equals(actionId)) {
            revertChanges(changeRows.stream().map(row -> row.change().path()).toList(), false);
            return true;
        }
        if (ACP_TURN_REVERT.equals(actionId)) {
            revertChanges(latestTurnPaths(), false);
            return true;
        }
        if (ACP_REVERT_CONFIRM.equals(actionId)) {
            PendingRevert waiting = pendingRevert;
            pendingRevert = null;
            if (waiting != null) revertChanges(waiting.paths(), true);
            return true;
        }
        if (ACP_REVERT_CANCEL.equals(actionId)) {
            pendingRevert = null;
            announce("Revert cancelled");
            return true;
        }
        if (ACP_TOOL_DIFF.equals(actionId)) {
            openToolDiff(actionToolId);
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
        if (ACP_FILE_ATTACH.equals(actionId)) {
            attachSelectedFile();
            return true;
        }
        if (ACP_FILE_DISMISS.equals(actionId)) {
            fileCompletionDismissed = true;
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
        renderedChanges.clear();
        renderedTools.clear();
        permissionStartRow = -1;
        permissionChoiceByVisibleRow = List.of();
        promptRow = Math.max(TRANSCRIPT_TOP + 1, area.height() - 1 - ROWS_BELOW_PROMPT - changesRows(area));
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
            renderAgentPicker(frame, area, active);
            return;
        }
        ChatSession session = activeSession();
        if (session == null) {
            renderEmpty(frame, area, active);
            return;
        }
        inputTop = promptRow - 1 - (session.attachments.isEmpty() ? 0 : 1);
        syncFileCompletion();
        renderTranscript(frame, area, session, active);
        renderPermission(frame, area, session, active);
        renderCommandPopup(frame, area, session, active);
        renderFileCompletion(frame, area, session, active);
        renderAttachments(frame, area, session, active);
        renderPrompt(frame, area, session, active);
        renderChanges(frame, area, active, changesRows(area));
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

    private void renderAgentPicker(Frame frame, Rect area, ShellThemes active) {
        Style body = active.resolver("tool-window").toStyle();
        Style dim = body.dim();
        int rowWidth = area.width() - 2 * CONTENT_INSET;
        List<Line> lines = new ArrayList<>();
        lines.add(Line.styled("Choose an agent [Enter] [Esc]", body));
        int availableRows = Math.max(1, area.height() - 5);
        int first = selectedAgent;
        int used = agentRows(agentChoices.get(selectedAgent));
        while (first > 0 && used + agentRows(agentChoices.get(first - 1)) <= availableRows) {
            first--;
            used += agentRows(agentChoices.get(first));
        }
        int shown = 0;
        for (int index = first; index < agentChoices.size(); index++) {
            AcpChatPort.Agent agent = agentChoices.get(index);
            shown += agentRows(agent);
            if (shown > availableRows && index > first) break;
            String label = (index == selectedAgent ? "> " : "  ") + plainText(agent.name())
                    + (agent.available() ? " (ready)" : " (unavailable)");
            lines.add(Line.styled(label, body));
            renderedAgents.add(new AgentHit(index, area.y() + TRANSCRIPT_TOP + lines.size() - 1));
            String hint = unavailableHint(agent);
            if (!hint.isEmpty()) {
                lines.add(Line.styled("    " + fit(hint, rowWidth - 4), dim));
                renderedAgents.add(new AgentHit(index, area.y() + TRANSCRIPT_TOP + lines.size() - 1));
            }
        }
        historyRow = area.y() + TRANSCRIPT_TOP + lines.size();
        lines.add(Line.styled("  Earlier sessions [Ctrl+O]", body));
        AcpChatPort.Agent selected = agentChoices.get(selectedAgent);
        frame.renderWidget(Paragraph.builder().text(Text.from(lines)).build(),
                new Rect(area.x() + CONTENT_INSET, area.y() + TRANSCRIPT_TOP,
                        area.width() - 2 * CONTENT_INSET, area.height() - TRANSCRIPT_TOP));
        int detailsY = area.y() + TRANSCRIPT_TOP + lines.size();
        frame.renderWidget(Paragraph.builder().text(Text.from(plainText(notice.isBlank() ? selected.reason() : notice)))
                        .overflow(Overflow.WRAP_WORD).build(),
                new Rect(area.x() + CONTENT_INSET, detailsY, area.width() - 2 * CONTENT_INSET,
                        Math.max(0, area.bottom() - detailsY)));
    }

    private static int agentRows(AcpChatPort.Agent agent) {
        return unavailableHint(agent).isEmpty() ? 1 : 2;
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
        int bottom = area.y() + inputTop;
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
                List<Line> lines = item instanceof ToolBlock tool ? toolLines(tool, active, hasChange(tool.id))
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
                if (headerShown && visibleHeight > 0 && item instanceof ToolBlock tool && hasChange(tool.id)) {
                    renderedTools.add(new ToolHit(TRANSCRIPT_TOP + used, tool.id));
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

    private boolean changesVisible() {
        return changesOpen && !agentPickerOpen && activeSession() != null;
    }

    private int changesRows(Rect area) {
        if (!changesVisible()) return 0;
        int body = changeRows.isEmpty() ? 1 : 2 * Math.min(changeRows.size(), CHANGE_ROWS_SHOWN);
        return Math.min(1 + body, Math.max(0, area.height() - TRANSCRIPT_TOP - 4));
    }

    private void toggleChanges() {
        if (!changesOpen) {
            changesOpen = true;
            changesFocused = true;
        } else if (!changesFocused) {
            changesFocused = true;
        } else {
            changesOpen = false;
            changesFocused = false;
        }
        refreshChanges();
    }

    private void refreshChanges() {
        ChatSession session = activeSession();
        List<ChangeRow> rows = session == null || session.id == null || chat == null ? List.of()
                : chat.fileChanges(session.id).stream().map(this::changeRow).toList();
        if (!pendingRevertFor(session)) {
            pendingRevert = null;
        }
        changeRows = rows;
        changeSelection = Math.clamp(changeSelection, 0, Math.max(0, rows.size() - 1));
        publishAgentChanges();
    }

    /** Shows the unreviewed agent changes of every session in the editor: the gutter and the tab marker. */
    private void publishAgentChanges() {
        if (editor == null || chat == null) return;
        Map<Path, Optional<String>> bases = new HashMap<>();
        Set<Path> unreviewed = new HashSet<>();
        for (ChatSession session : sessions) {
            if (session.id == null) continue;
            for (AgentFileChange change : chat.fileChanges(session.id)) {
                Path file = Path.of(change.path());
                unreviewed.add(file);
                if (change.restorable() && !isLargeOnDisk(file)) {
                    bases.put(file, change.existedBefore() ? Optional.of(change.snapshot()) : Optional.empty());
                }
            }
        }
        editor.publishAgentChanges(bases, unreviewed);
    }

    private ChangeRow changeRow(AgentFileChange change) {
        Path file = Path.of(change.path());
        if (!change.restorable() || isLargeOnDisk(file)) return new ChangeRow(change, -1, -1);
        DiffModel model = DiffModel.of(change.existedBefore() ? Optional.of(change.snapshot()) : Optional.empty(),
                currentText(file), file.getFileName().toString());
        int added = 0;
        int removed = 0;
        for (DiffModel.UnifiedLine line : model.unified()) {
            if (line.kind() == DiffModel.LineKind.ADDED) added++;
            if (line.kind() == DiffModel.LineKind.REMOVED) removed++;
        }
        return new ChangeRow(change, added, removed);
    }

    private static boolean isLargeOnDisk(Path file) {
        try {
            return Files.size(file) > AcpChatPort.MAX_FILE_CHANGE_BYTES;
        } catch (IOException missing) {
            return false;
        }
    }

    private boolean pendingRevertFor(ChatSession session) {
        return pendingRevert != null && session != null && pendingRevert.sessionId().equals(session.id);
    }

    private Optional<String> currentText(Path file) {
        Optional<String> open = editor == null ? Optional.empty() : editor.openText(file);
        if (open.isPresent() || !Files.isRegularFile(file)) {
            return open;
        }
        try {
            return Optional.of(Files.readString(file));
        } catch (IOException unreadable) {
            return Optional.empty();
        }
    }

    /** Shows an outcome in the notice line and in the transcript, which stays visible while a session is open. */
    private void announce(String message) {
        notice = message;
        ChatSession session = activeSession();
        if (session != null) {
            session.addNotice(message);
        }
    }

    /** The files whose last write belongs to the latest turn that changed a file of this session. */
    private List<String> latestTurnPaths() {
        int latest = changeRows.stream().mapToInt(row -> row.change().turn()).max().orElse(-1);
        return changeRows.stream().filter(row -> row.change().turn() == latest)
                .map(row -> row.change().path()).toList();
    }

    private Optional<ChangeRow> selectedChange() {
        return changeSelection < changeRows.size() ? Optional.of(changeRows.get(changeSelection)) : Optional.empty();
    }

    private boolean hasChange(String toolId) {
        return !toolId.isBlank() && changeRows.stream().anyMatch(row -> row.change().toolCallId().equals(toolId));
    }

    private String latestChangedToolId(ChatSession session) {
        for (int index = session.blocks.size() - 1; index >= 0; index--) {
            if (session.blocks.get(index) instanceof ToolBlock tool && "completed".equals(tool.status)
                    && hasChange(tool.id)) {
                return tool.id;
            }
        }
        return "";
    }

    private void openToolDiff(String toolId) {
        Optional<ChangeRow> row = changeRows.stream().filter(candidate -> candidate.change().toolCallId().equals(toolId))
                .filter(candidate -> !toolId.isBlank()).findFirst();
        if (row.isEmpty()) {
            announce("This card has no recorded file change");
            return;
        }
        openChangeDiff(row.get());
    }

    private void openChangeDiff(ChangeRow row) {
        if (editor == null) {
            announce("The editor is not available");
            return;
        }
        Path file = Path.of(row.change().path());
        if (!row.change().restorable() || isLargeOnDisk(file)) {
            announce("Too large to compare: " + fileName(row.change().path()));
            return;
        }
        Optional<String> before = row.change().existedBefore() ? Optional.of(row.change().snapshot()) : Optional.empty();
        editor.openDiff(file, before, currentText(file), BEFORE_AGENT);
    }

    private void keepSelectedChange() {
        ChatSession session = activeSession();
        selectedChange().ifPresent(row -> {
            if (session != null && session.id != null) {
                chat.keepFileChange(session.id, row.change().path());
                announce("Kept " + fileName(row.change().path()));
            }
        });
        refreshChanges();
    }

    /** Restores each file, asking first for the ones the user changed after the agent's write. */
    private void revertChanges(List<String> paths, boolean confirmed) {
        ChatSession session = activeSession();
        if (session == null || session.id == null || paths.isEmpty()) return;
        List<String> waiting = new ArrayList<>();
        int reverted = 0;
        int refused = 0;
        for (String path : paths) {
            ChangeRow row = changeRows.stream().filter(candidate -> candidate.change().path().equals(path))
                    .findFirst().orElse(null);
            RevertOutcome outcome = chat.revertFileChange(session.id, path, confirmed);
            if (outcome == RevertOutcome.REVERTED) {
                reverted++;
                if (row != null && editor != null) {
                    if (row.change().existedBefore()) {
                        editor.replaceOpenText(Path.of(path), row.change().snapshot());
                    } else {
                        editor.discardOpenFile(Path.of(path));
                    }
                }
            } else if (outcome == RevertOutcome.NEEDS_CONFIRMATION) {
                waiting.add(path);
            } else {
                refused++;
            }
        }
        if (waiting.isEmpty()) {
            announce("Reverted " + reverted + (refused == 0 ? "" : ", " + refused + " not reverted"));
        } else {
            Set<String> awaiting = new LinkedHashSet<>();
            if (pendingRevertFor(session)) {
                awaiting.addAll(pendingRevert.paths());
            }
            awaiting.addAll(waiting);
            pendingRevert = new PendingRevert(session.id, List.copyOf(awaiting));
            announce(awaiting.size() + " edited by hand: Enter reverts, Esc cancels");
        }
        refreshChanges();
    }

    private void renderChanges(Frame frame, Rect area, ShellThemes active, int rows) {
        if (rows <= 0) return;
        int relativeTop = promptRow + 2;
        int top = area.y() + relativeTop;
        int width = area.width() - 2 * CONTENT_INSET;
        Style heading = active.resolver("tool-window-title").toStyle();
        Style body = active.resolver("tool-window").toStyle();
        Style dim = body.dim();
        boolean ascii = iconMode == IconMode.ASCII;
        List<Line> lines = new ArrayList<>();
        lines.add(Line.styled(pendingRevertFor(activeSession()) ? "Edited by hand: Enter or Esc"
                : "Changes (" + changeRows.size() + ")", heading));
        if (changeRows.isEmpty()) lines.add(Line.styled("No files changed yet", dim));
        int start = Math.min(changeSelection, Math.max(0, changeRows.size() - CHANGE_ROWS_SHOWN));
        for (int index = start; index < Math.min(changeRows.size(), start + CHANGE_ROWS_SHOWN); index++) {
            ChangeRow row = changeRows.get(index);
            boolean selected = changesFocused && index == changeSelection;
            String marker = selected ? (ascii ? "> " : "▸ ") : "  ";
            renderedChanges.add(new ChangeHit(relativeTop + lines.size(), index));
            lines.add(Line.styled(marker + changeHeading(row, width - marker.length()), selected ? heading : body));
            renderedChanges.add(new ChangeHit(relativeTop + lines.size(), index));
            lines.add(Line.styled("    " + fit(plainText(row.change().toolTitle()), width - 4), dim));
        }
        int visible = Math.min(rows, lines.size());
        frame.renderWidget(Paragraph.builder().text(Text.from(lines.subList(0, visible))).build(),
                new Rect(area.x() + CONTENT_INSET, top, width, visible));
    }

    private String changeHeading(ChangeRow row, int width) {
        AgentFileChange change = row.change();
        String stats = row.added() < 0 ? " (too large)" : " +" + row.added() + " -" + row.removed();
        String turn = " t" + change.turn();
        String edited = change.editedByHand() ? " *" : "";
        int room = Math.max(1, width - stats.length() - turn.length() - edited.length());
        return fit(fileName(change.path()), room) + stats + turn + edited;
    }

    private static String fileName(String path) {
        Path name = Path.of(path).getFileName();
        return name == null ? path : plainText(name.toString());
    }

    private static String fit(String text, int max) {
        if (text.length() <= max) return text;
        return max <= 1 ? "" : text.substring(0, max - 1) + "…";
    }

    static String unavailableHint(AcpChatPort.Agent agent) {
        if (agent.available()) return "";
        if (agent.unavailability() == null) {
            String reason = plainText(firstLine(agent.reason()));
            return reason.isEmpty() ? "unavailable" : reason;
        }
        return switch (agent.unavailability()) {
            case NOT_ON_PATH -> "not on PATH";
            case DISABLED -> "disabled";
            case LOGIN_NEEDED -> "login needed";
            case HANDSHAKE_FAILED -> "handshake failed: " + plainText(firstLine(agent.reason()));
        };
    }

    static String unavailableStep(AcpChatPort.Agent agent) {
        if (agent.unavailability() == null) return "Check the agent setup in docs/acp-agents.md, then restart Vintelli.";
        return switch (agent.unavailability()) {
            case NOT_ON_PATH -> "Install the agent and put its executable on the PATH, then restart Vintelli (docs/acp-agents.md).";
            case DISABLED -> "Set vintelli.acp.enabled=true and restart Vintelli (docs/acp-agents.md).";
            case LOGIN_NEEDED -> "Log in to the agent outside Vintelli, then restart Vintelli (docs/acp-agents.md).";
            case HANDSHAKE_FAILED -> "Check the agent's version and setup, then restart Vintelli (docs/acp-agents.md).";
        };
    }

    private static String firstLine(String text) {
        return text == null ? "" : text.strip().lines().findFirst().orElse("");
    }

    private static String toolHeading(ToolBlock tool, boolean diffAvailable) {
        String title = tool.title.isBlank() ? "Tool call" : tool.title;
        return Stream.of(title, tool.name, tool.status, diffAvailable ? "diff" : "").filter(part -> !part.isBlank())
                .collect(Collectors.joining(" · ", "◆ ", ""));
    }

    private static List<Line> toolLines(ToolBlock tool, ShellThemes active, boolean diffAvailable) {
        List<Line> lines = new ArrayList<>();
        lines.add(Line.styled(toolHeading(tool, diffAvailable), active.resolver("tool-window-title").toStyle()));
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
        if (pending == null || inputTop <= TRANSCRIPT_TOP) return;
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
        int maxRows = Math.max(1, Math.min(lines.size(), inputTop - TRANSCRIPT_TOP));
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
        return Math.max(lastArea.y() + TRANSCRIPT_TOP, lastArea.y() + inputTop - count - 1);
    }

    private void renderPrompt(Frame frame, Rect area, ChatSession session, ShellThemes active) {
        int boxTop = promptRow - 1;
        int width = area.width() - 2 * CONTENT_INSET;
        if (boxTop <= TAB_ROW || promptRow + 1 >= area.height() - 1 || width < 4) return;
        int inner = width - 2;
        boolean ascii = iconMode == IconMode.ASCII;
        String horizontal = ascii ? "-" : "─";
        String vertical = ascii ? "|" : "│";
        Style base = active.idResolver(ACP_INPUT_ID).toStyle();
        String action = session.prompting ? "[Enter] Cancel" : "[Enter] Send";
        int textRoom = Math.max(1, inner - INPUT_PREFIX.length() - action.length() - 1);
        String body;
        Style bodyStyle = base;
        if (input.isEmpty()) {
            body = fit(placeholder(session), textRoom);
            bodyStyle = base.dim();
        } else {
            String flat = input.replace("\n", ascii ? "\\n" : NEWLINE_MARK);
            body = flat.length() <= textRoom ? flat : "…" + flat.substring(flat.length() - textRoom + 1);
        }
        int padding = Math.max(0, inner - INPUT_PREFIX.length() - body.length() - 1 - action.length());
        String topLeft = ascii ? "+" : "┌";
        String topRight = ascii ? "+" : "┐";
        String bottomLeft = ascii ? "+" : "└";
        String bottomRight = ascii ? "+" : "┘";
        List<Line> lines = List.of(
                Line.styled(topLeft + horizontal.repeat(inner) + topRight, base),
                Line.from(Span.styled(vertical, base), Span.styled(INPUT_PREFIX, base), Span.styled(body, bodyStyle),
                        Span.styled(" " + action + " ".repeat(padding), base), Span.styled(vertical, base)),
                Line.styled(bottomLeft + horizontal.repeat(inner) + bottomRight, base));
        frame.renderWidget(Paragraph.builder().text(Text.from(lines)).style(base).build(),
                new Rect(area.x() + CONTENT_INSET, area.y() + boxTop, width, INPUT_BOX_ROWS));
    }

    private String placeholder(ChatSession session) {
        return "Message " + session.agentName + " (Enter sends, Shift+Enter adds a line)";
    }

    private void renderCommandPopup(Frame frame, Rect area, ChatSession session, ShellThemes active) {
        if (!commandPopupOpen(session)) return;
        List<AcpChatPort.Command> matches = commandMatches(session);
        int rows = Math.min(Math.min(matches.size(), MAX_COMMAND_ROWS), inputTop - TRANSCRIPT_TOP);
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
                new Rect(area.x() + CONTENT_INSET, area.y() + inputTop - rows, area.width() - 2 * CONTENT_INSET, rows));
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

    boolean addContext(ContextAttachment attachment) {
        if (chat == null) {
            return false;
        }
        if (activeSession() == null && !agentPickerOpen) {
            openSession();
        }
        ChatSession session = activeSession();
        if (session == null) {
            pendingAttachments.add(attachment);
        } else {
            session.attachments.add(attachment);
        }
        return true;
    }

    private void renderAttachments(Frame frame, Rect area, ChatSession session, ShellThemes active) {
        if (session == null || session.attachments.isEmpty()) return;
        String chips = session.attachments.stream()
                .map(attachment -> "[" + plainText(attachment.label()) + "]")
                .collect(Collectors.joining(" "));
        frame.renderWidget(Paragraph.builder().text(Text.from(chips))
                        .style(active.resolver("tool-window-title").toStyle()).build(),
                new Rect(area.x() + CONTENT_INSET, area.y() + inputTop, area.width() - 2 * CONTENT_INSET, 1));
    }

    private void renderFileCompletion(Frame frame, Rect area, ChatSession session, ShellThemes active) {
        if (!fileCompletionOpen(session)) return;
        List<FileMatch> matches = fileMatches.view().files();
        int rows = Math.min(Math.min(matches.size(), MAX_COMMAND_ROWS), inputTop - TRANSCRIPT_TOP);
        if (rows <= 0) return;
        int selected = Math.min(fileMatches.selected(), matches.size() - 1);
        int first = Math.max(0, selected - rows + 1);
        List<Line> lines = new ArrayList<>(rows);
        for (int index = first; index < first + rows; index++) {
            boolean current = index == selected;
            lines.add(Line.styled((current ? "› " : "  ") + plainText(matches.get(index).file().toString()),
                    active.resolver(current ? "tool-window-title" : "tool-window").toStyle()));
        }
        frame.renderWidget(Paragraph.builder().text(Text.from(lines)).build(),
                new Rect(area.x() + CONTENT_INSET, area.y() + inputTop - rows, area.width() - 2 * CONTENT_INSET, rows));
    }

    private boolean fileCompletionOpen(ChatSession session) {
        return fileMatches != null && session != null && session.permission == null && !session.prompting
                && !fileCompletionDismissed && mentionQuery() != null;
    }

    private void syncFileCompletion() {
        if (fileMatches == null) return;
        String query = mentionQuery();
        if (query == null) {
            if (fileMatches.isOpen()) fileMatches.close();
            return;
        }
        if (!fileMatches.isOpen() || !query.startsWith(fileMatches.query())) {
            fileMatches.open(ProjectSearchModel.Mode.FILES);
        }
        query.substring(fileMatches.query().length()).codePoints().forEach(fileMatches::type);
    }

    private String mentionQuery() {
        String token = input.substring(mentionStart());
        return token.startsWith("@") ? token.substring(1) : null;
    }

    private int mentionStart() {
        int start = input.length();
        while (start > 0 && !Character.isWhitespace(input.charAt(start - 1))) start--;
        return start;
    }

    private void attachSelectedFile() {
        ChatSession session = activeSession();
        FileMatch match = fileMatches == null ? null : fileMatches.selectedFile();
        if (session == null || match == null) return;
        input = input.substring(0, mentionStart());
        session.attachments.add(ContextAttachment.wholeFile(match.file(), null));
        fileMatches.close();
        resetCommandPopup();
    }

    private static String promptWithAttachments(String prompt, List<ContextAttachment> attachments) {
        if (attachments.isEmpty()) return prompt;
        String labels = attachments.stream().map(attachment -> "`" + plainText(attachment.label()) + "`")
                .collect(Collectors.joining(" "));
        return prompt.isEmpty() ? "Attached: " + labels : prompt + "\n\nAttached: " + labels;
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
            notice = plainText(agent.reason()) + "\n" + unavailableStep(agent);
            return;
        }
        agentPickerOpen = false;
        int number = ++sessionSequence;
        String agentName = plainText(agent.name());
        String title = agent.id().equals("configured") ? "Chat " + number : agentName + " " + number;
        ChatSession session = new ChatSession("opening-" + UUID.randomUUID(), title, agentName, number);
        session.attachments.addAll(pendingAttachments);
        pendingAttachments.clear();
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
        ChatSession session = new ChatSession("opening-" + UUID.randomUUID(), AcpSessionHistory.tabTitle(stored),
                plainText(view.agentName()), ++sessionSequence);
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
        List<ContextAttachment> attached = session == null ? List.of() : List.copyOf(session.attachments);
        if (session == null || session.opening || session.prompting || (prompt.isBlank() && attached.isEmpty())) return;
        input = "";
        session.attachments.clear();
        session.addMarkdown("You", promptWithAttachments(prompt, attached));
        session.prompting = true;
        scrollOffset = 0;
        worker.submit(() -> {
            try {
                chat.prompt(session.id, prompt, attached);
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
        publishAgentChanges();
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
            if ("completed".equals(toolCall.status())) {
                refreshChanges();
            }
        } else if (update instanceof AcpChatPort.TurnStopped stopped) {
            session.addNotice("Turn stopped: " + stopped.reason());
            refreshChanges();
        } else if (update instanceof AcpChatPort.Failure failure) {
            session.addNotice("Agent error: " + failure.message());
            refreshChanges();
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
        private final String agentName;
        private final int number;
        private final List<ChatBlock> blocks = new ArrayList<>();
        private final List<ContextAttachment> attachments = new ArrayList<>();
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

        private ChatSession(String id, String title, String agentName, int number) {
            this.id = id;
            this.title = title;
            this.agentName = agentName;
            this.number = number;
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
                tool = new ToolBlock(update.id(), plainText(update.title()), plainText(update.name()), plainText(update.status()),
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
        private final String id;
        private String title;
        private String name;
        private String status;
        private String diff;
        private ToolBlock(String id, String title, String name, String status, String diff) {
            this.id = id; this.title = title; this.name = name; this.status = status; this.diff = diff;
        }
    }

    private record NoticeBlock(String text) implements ChatBlock { }
    private record PendingPermission(PermissionRequest request, CompletableFuture<PermissionChoice> answer) { }
    private record TabHit(int index, int start, int end) { }
    private record ChangeRow(AgentFileChange change, int added, int removed) { }
    private record ChangeHit(int row, int index) { }
    private record ToolHit(int row, String id) { }
    private record PendingRevert(String sessionId, List<String> paths) { }
    private record AgentHit(int index, int row) { }
    private record SessionHit(int index, int row) { }
    private record ThoughtHit(int row, ThoughtBlock block) { }
}
