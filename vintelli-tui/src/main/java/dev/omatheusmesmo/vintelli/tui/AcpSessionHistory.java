package dev.omatheusmesmo.vintelli.tui;

import java.util.Comparator;
import java.util.List;

import dev.omatheusmesmo.vintelli.api.acp.AcpChatPort.SessionSummary;

/** The sessions one ACP agent stored for the project, newest first, as the history list shows them. */
final class AcpSessionHistory {

    private static final Comparator<SessionSummary> NEWEST_FIRST = Comparator.comparing(SessionSummary::updatedAt).reversed();
    private static final int MAX_TAB_TITLE = 24;
    private static final String UNTITLED_TAB = "Earlier session";

    enum State { LOADING, READY, UNAVAILABLE, FAILED }

    private final String agentId;
    private final String agentName;
    private State state = State.LOADING;
    private String message = "";
    private String notice = "";
    private List<SessionSummary> sessions = List.of();
    private int selected;

    AcpSessionHistory(String agentId, String agentName) {
        this.agentId = agentId;
        this.agentName = agentName;
    }

    String agentId() {
        return agentId;
    }

    String agentName() {
        return agentName;
    }

    State state() {
        return state;
    }

    String message() {
        return message;
    }

    String notice() {
        return notice;
    }

    List<SessionSummary> sessions() {
        return sessions;
    }

    int selected() {
        return selected;
    }

    void ready(List<SessionSummary> listed) {
        sessions = listed.stream().sorted(NEWEST_FIRST).toList();
        selected = 0;
        state = State.READY;
    }

    void unavailable(String reason) {
        state = State.UNAVAILABLE;
        message = reason;
    }

    void failed(String failure) {
        state = State.FAILED;
        message = failure;
    }

    void openFailed(String failure) {
        state = State.READY;
        notice = failure;
    }

    boolean canOpen() {
        return state == State.READY && !sessions.isEmpty();
    }

    SessionSummary selectedSession() {
        return sessions.get(selected);
    }

    void select(int index) {
        if (index >= 0 && index < sessions.size()) {
            selected = index;
        }
    }

    void moveSelection(int delta) {
        if (!sessions.isEmpty()) {
            selected = Math.max(0, Math.min(sessions.size() - 1, selected + delta));
        }
    }

    static String rowText(SessionSummary session) {
        String title = AcpAgentsToolWindow.plainText(session.title()).strip();
        String shownTitle = title.isEmpty() ? session.remoteId() : title;
        String activity = session.updatedAt().isBlank() ? "no activity date" : session.updatedAt();
        return shownTitle + "  " + activity;
    }

    static String tabTitle(SessionSummary session) {
        String title = AcpAgentsToolWindow.plainText(session.title().isBlank() ? session.remoteId() : session.title()).strip();
        if (title.isEmpty()) {
            return UNTITLED_TAB;
        }
        return title.length() <= MAX_TAB_TITLE ? title : title.substring(0, MAX_TAB_TITLE - 1) + "…";
    }
}
