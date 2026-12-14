package dev.omatheusmesmo.vintelli.tui.hierarchy;

import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability.CallSite;
import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability.SourcePosition;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The call tree of the Call Hierarchy window: the incoming or outgoing calls of one symbol, expanded on demand. The
 * model keeps no request of its own. The window asks for a level with {@link #begin} or {@link #expand} and hands the
 * answer back with {@link #receiveRoot} or {@link #receiveChildren}, together with the generation the request was
 * made in. An answer from an earlier generation, such as one that arrives after the direction was toggled, is dropped.
 */
public final class CallTree {

    /** Which way the tree follows the calls: the callers of the symbol, or the calls the symbol makes. */
    public enum Direction {
        INCOMING("Incoming calls", "callers", "outgoing"),
        OUTGOING("Outgoing calls", "callees", "incoming");

        private final String title;
        private final String noun;
        private final String other;

        Direction(String title, String noun, String other) {
            this.title = title;
            this.noun = noun;
            this.other = other;
        }

        public String title() {
            return title;
        }

        public String noun() {
            return noun;
        }

        public String otherTitle() {
            return other;
        }

        public Direction toggled() {
            return this == INCOMING ? OUTGOING : INCOMING;
        }
    }

    /** The state of the whole tree: the root level of the last request. */
    public enum Status {
        IDLE, LOADING, READY, EMPTY, UNAVAILABLE, FAILED
    }

    /** The state of one node: a node expands on request, and shows why an expansion came back empty or failed. */
    public enum NodeState {
        COLLAPSED, LOADING, EXPANDED, EMPTY, FAILED
    }

    /** One call site in the tree, with the calls loaded beneath it once it has been expanded. */
    public static final class Node {

        private final CallSite site;
        private final List<Node> children = new ArrayList<>();
        private NodeState state = NodeState.COLLAPSED;
        private boolean loaded;
        private String note = "";

        private Node(CallSite site) {
            this.site = site;
        }

        public CallSite site() {
            return site;
        }

        public NodeState state() {
            return state;
        }

        public String note() {
            return note;
        }

        public List<Node> children() {
            return List.copyOf(children);
        }
    }

    /** One visible row of the tree: the node and how deep it sits below the root level. */
    public record Row(Node node, int depth) {
    }

    /** A request for the calls beneath a node, to be answered through {@link #receiveChildren}. */
    public record Expansion(Node node, long generation) {
    }

    private final List<Node> roots = new ArrayList<>();
    private Direction direction = Direction.INCOMING;
    private String symbol = "";
    private SourcePosition position;
    private Status status = Status.IDLE;
    private String reason = "";
    private long generation;

    /**
     * Starts a new root level and returns the generation its answer has to carry.
     */
    public long begin(String symbol, SourcePosition position, Direction direction) {
        this.symbol = symbol;
        this.position = position;
        this.direction = direction;
        roots.clear();
        status = Status.LOADING;
        reason = "";
        generation++;
        return generation;
    }

    public void receiveRoot(long answeredGeneration, CapabilityResult<List<CallSite>> result) {
        if (answeredGeneration != generation || status != Status.LOADING) {
            return;
        }
        if (result instanceof CapabilityResult.Ok<List<CallSite>> ok) {
            roots.addAll(nodesOf(ok.value()));
            status = ok.value().isEmpty() ? Status.EMPTY : Status.READY;
            return;
        }
        CapabilityFailure failure = result.failureOf().orElseThrow();
        reason = reasonOf(failure);
        status = "unavailable".equals(failure.reason()) ? Status.UNAVAILABLE : Status.FAILED;
    }

    /**
     * Marks a collapsed or failed node as loading and returns the request for its calls. A node that already loaded
     * its calls is only shown again, and a node that is loading or empty asks for nothing.
     */
    public Optional<Expansion> expand(Node node) {
        if (node.state != NodeState.COLLAPSED && node.state != NodeState.FAILED) {
            return Optional.empty();
        }
        if (node.loaded) {
            node.state = NodeState.EXPANDED;
            return Optional.empty();
        }
        node.state = NodeState.LOADING;
        node.note = "";
        return Optional.of(new Expansion(node, generation));
    }

    public void receiveChildren(Expansion expansion, CapabilityResult<List<CallSite>> result) {
        Node node = expansion.node();
        if (expansion.generation() != generation || node.state != NodeState.LOADING) {
            return;
        }
        if (result instanceof CapabilityResult.Ok<List<CallSite>> ok) {
            node.loaded = true;
            node.children.clear();
            node.children.addAll(nodesOf(ok.value()));
            node.state = ok.value().isEmpty() ? NodeState.EMPTY : NodeState.EXPANDED;
            node.note = ok.value().isEmpty() ? "no " + direction.noun() : "";
            return;
        }
        node.state = NodeState.FAILED;
        node.note = "failed: " + reasonOf(result.failureOf().orElseThrow());
    }

    public void collapse(Node node) {
        if (node.state == NodeState.EXPANDED) {
            node.state = NodeState.COLLAPSED;
        }
    }

    /** The rows the window shows: every root, and beneath each expanded node its calls, depth first. */
    public List<Row> rows() {
        List<Row> rows = new ArrayList<>();
        for (Node root : roots) {
            addRows(rows, root, 0);
        }
        return List.copyOf(rows);
    }

    public Status status() {
        return status;
    }

    public String reason() {
        return reason;
    }

    public String symbol() {
        return symbol;
    }

    public SourcePosition position() {
        return position;
    }

    public Direction direction() {
        return direction;
    }

    public long generation() {
        return generation;
    }

    private static void addRows(List<Row> rows, Node node, int depth) {
        rows.add(new Row(node, depth));
        if (node.state == NodeState.EXPANDED) {
            for (Node child : node.children) {
                addRows(rows, child, depth + 1);
            }
        }
    }

    private static List<Node> nodesOf(List<CallSite> sites) {
        return sites.stream().map(Node::new).toList();
    }

    private static String reasonOf(CapabilityFailure failure) {
        return failure.detail().isBlank() ? failure.reason() : failure.detail();
    }
}
