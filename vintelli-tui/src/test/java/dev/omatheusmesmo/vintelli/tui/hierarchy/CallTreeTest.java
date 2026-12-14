package dev.omatheusmesmo.vintelli.tui.hierarchy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability.CallSite;
import dev.omatheusmesmo.vintelli.api.capability.CallHierarchyCapability.SourcePosition;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import org.junit.jupiter.api.Test;

class CallTreeTest {

    private static final SourcePosition TARGET = new SourcePosition(Path.of("Target.java"), 0, 0);
    private static final SourcePosition MAIN = new SourcePosition(Path.of("Caller.java"), 2, 4);
    private static final SourcePosition OTHER = new SourcePosition(Path.of("Other.java"), 5, 0);
    private static final SourcePosition TOP = new SourcePosition(Path.of("Top.java"), 9, 4);

    @Test
    void rootLevelListsTheCallersWithTheirContainerAndPosition() {
        CallTree tree = new CallTree();
        long generation = tree.begin("helper", TARGET, CallTree.Direction.INCOMING);
        tree.receiveRoot(generation, ok(new CallSite("main", "Caller", MAIN), new CallSite("other", "Other", OTHER)));

        assertEquals(CallTree.Status.READY, tree.status());
        assertEquals(List.of("main", "other"), names(tree.rows()));
        assertEquals("Caller", tree.rows().getFirst().node().site().container());
        assertEquals(MAIN, tree.rows().getFirst().node().site().position());
        assertEquals(0, tree.rows().getFirst().depth());
        assertEquals(CallTree.NodeState.COLLAPSED, tree.rows().getFirst().node().state());
    }

    @Test
    void anEmptyAnswerIsReportedAsEmptyWithoutRows() {
        CallTree tree = new CallTree();
        long generation = tree.begin("helper", TARGET, CallTree.Direction.INCOMING);
        tree.receiveRoot(generation, ok());

        assertEquals(CallTree.Status.EMPTY, tree.status());
        assertTrue(tree.rows().isEmpty());
    }

    @Test
    void aFailedAnswerKeepsItsReasonAndIsNotReportedAsUnavailable() {
        CallTree tree = new CallTree();
        long generation = tree.begin("helper", TARGET, CallTree.Direction.INCOMING);
        tree.receiveRoot(generation, CapabilityResult.failed(
                new CapabilityFailure("not-resolvable", "the position does not resolve to a symbol")));

        assertEquals(CallTree.Status.FAILED, tree.status());
        assertEquals("the position does not resolve to a symbol", tree.reason());
        assertTrue(tree.rows().isEmpty());
    }

    @Test
    void aMissingLanguageServerIsReportedAsUnavailable() {
        CallTree tree = new CallTree();
        long generation = tree.begin("helper", TARGET, CallTree.Direction.INCOMING);
        tree.receiveRoot(generation, CapabilityResult.failed(new CapabilityFailure("unavailable", "no server")));

        assertEquals(CallTree.Status.UNAVAILABLE, tree.status());
        assertEquals("no server", tree.reason());
    }

    @Test
    void expandingANodeAddsOneLevelBelowIt() {
        CallTree tree = new CallTree();
        long generation = tree.begin("helper", TARGET, CallTree.Direction.INCOMING);
        tree.receiveRoot(generation, ok(new CallSite("main", "Caller", MAIN), new CallSite("other", "Other", OTHER)));

        CallTree.Node main = tree.rows().getFirst().node();
        CallTree.Expansion expansion = tree.expand(main).orElseThrow();
        tree.receiveChildren(expansion, ok(new CallSite("top", "Top", TOP)));

        assertEquals(CallTree.NodeState.EXPANDED, main.state());
        assertEquals(List.of("main", "top", "other"), names(tree.rows()));
        assertEquals(1, tree.rows().get(1).depth());
    }

    @Test
    void aNodeThatIsAlreadyLoadingAsksForNothingMore() {
        CallTree tree = new CallTree();
        long generation = tree.begin("helper", TARGET, CallTree.Direction.INCOMING);
        tree.receiveRoot(generation, ok(new CallSite("main", "Caller", MAIN)));
        CallTree.Node main = tree.rows().getFirst().node();

        assertTrue(tree.expand(main).isPresent());
        assertEquals(CallTree.NodeState.LOADING, main.state());
        assertFalse(tree.expand(main).isPresent());
    }

    @Test
    void anEmptyExpansionSaysThereAreNoCallers() {
        CallTree tree = new CallTree();
        long generation = tree.begin("helper", TARGET, CallTree.Direction.INCOMING);
        tree.receiveRoot(generation, ok(new CallSite("other", "Other", OTHER)));
        CallTree.Node other = tree.rows().getFirst().node();

        tree.receiveChildren(tree.expand(other).orElseThrow(), ok());

        assertEquals(CallTree.NodeState.EMPTY, other.state());
        assertEquals("no callers", other.note());
        assertEquals(1, tree.rows().size());
    }

    @Test
    void aFailedExpansionShowsItsReasonAndCanBeRetried() {
        CallTree tree = new CallTree();
        long generation = tree.begin("helper", TARGET, CallTree.Direction.INCOMING);
        tree.receiveRoot(generation, ok(new CallSite("main", "Caller", MAIN)));
        CallTree.Node main = tree.rows().getFirst().node();

        tree.receiveChildren(tree.expand(main).orElseThrow(),
                CapabilityResult.failed(new CapabilityFailure("failed", "server closed the stream")));

        assertEquals(CallTree.NodeState.FAILED, main.state());
        assertEquals("failed: server closed the stream", main.note());
        assertTrue(tree.expand(main).isPresent(), "a failed node asks again when it is expanded");
    }

    @Test
    void aLoadedNodeIsShownAgainWithoutAskingTheServer() {
        CallTree tree = new CallTree();
        long generation = tree.begin("helper", TARGET, CallTree.Direction.INCOMING);
        tree.receiveRoot(generation, ok(new CallSite("main", "Caller", MAIN)));
        CallTree.Node main = tree.rows().getFirst().node();
        tree.receiveChildren(tree.expand(main).orElseThrow(), ok(new CallSite("top", "Top", TOP)));

        tree.collapse(main);
        assertEquals(List.of("main"), names(tree.rows()));
        assertFalse(tree.expand(main).isPresent());
        assertEquals(List.of("main", "top"), names(tree.rows()));
    }

    @Test
    void anAnswerFromBeforeTheDirectionToggleIsDropped() {
        CallTree tree = new CallTree();
        long incoming = tree.begin("helper", TARGET, CallTree.Direction.INCOMING);
        long outgoing = tree.begin("helper", TARGET, CallTree.Direction.OUTGOING);

        tree.receiveRoot(incoming, ok(new CallSite("main", "Caller", MAIN)));
        assertEquals(CallTree.Status.LOADING, tree.status());
        assertTrue(tree.rows().isEmpty());

        tree.receiveRoot(outgoing, ok(new CallSite("helperCallee", "Callee", OTHER)));
        assertEquals(CallTree.Direction.OUTGOING, tree.direction());
        assertEquals(List.of("helperCallee"), names(tree.rows()));
    }

    @Test
    void anExpansionFromAnEarlierLevelIsDroppedAfterANewRoot() {
        CallTree tree = new CallTree();
        long first = tree.begin("helper", TARGET, CallTree.Direction.INCOMING);
        tree.receiveRoot(first, ok(new CallSite("main", "Caller", MAIN)));
        CallTree.Expansion stale = tree.expand(tree.rows().getFirst().node()).orElseThrow();

        tree.begin("helper", TARGET, CallTree.Direction.OUTGOING);
        tree.receiveChildren(stale, ok(new CallSite("top", "Top", TOP)));

        assertEquals(CallTree.Status.LOADING, tree.status());
        assertTrue(tree.rows().isEmpty());
    }

    private static CapabilityResult<List<CallSite>> ok(CallSite... sites) {
        return CapabilityResult.ok(List.of(sites));
    }

    private static List<String> names(List<CallTree.Row> rows) {
        return rows.stream().map(row -> row.node().site().symbol()).toList();
    }
}
