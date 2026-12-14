package dev.omatheusmesmo.vintelli.tui.hierarchy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability.SourcePosition;
import dev.omatheusmesmo.vintelli.api.capability.TypeHierarchyCapability.TypeSite;
import org.junit.jupiter.api.Test;

class TypeTreeTest {

    private static final SourcePosition CARET = new SourcePosition(Path.of("Target.java"), 4, 2);

    @Test
    void supertypesAndSubtypesAreTheRootLevelOfTheirOwnDirection() {
        TypeTree tree = new TypeTree();
        long supertypes = tree.begin("Target", CARET, TypeTree.Direction.SUPERTYPES);
        tree.receiveRoot(supertypes, levelOf(site("Base")));
        assertEquals(TypeTree.Status.READY, tree.status());
        assertEquals(List.of("Base"), names(tree));

        long subtypes = tree.begin("Target", CARET, TypeTree.Direction.SUBTYPES);
        assertEquals(TypeTree.Status.LOADING, tree.status());
        assertTrue(tree.rows().isEmpty());
        tree.receiveRoot(subtypes, levelOf(site("Impl"), site("Other")));
        assertEquals(List.of("Impl", "Other"), names(tree));
        assertEquals(TypeTree.Direction.SUBTYPES, tree.direction());
    }

    @Test
    void expansionAsksOnceAndShowsTheTypesBeneathTheNode() {
        TypeTree tree = new TypeTree();
        tree.receiveRoot(tree.begin("Target", CARET, TypeTree.Direction.SUPERTYPES), levelOf(site("Base")));
        TypeTree.Node base = tree.rows().getFirst().node();

        Optional<TypeTree.Expansion> expansion = tree.expand(base);
        assertTrue(expansion.isPresent());
        assertEquals(TypeTree.NodeState.LOADING, base.state());
        assertTrue(tree.expand(base).isEmpty(), "a node that is loading asks for nothing");

        tree.receiveChildren(expansion.orElseThrow(), levelOf(site("Root")));
        assertEquals(TypeTree.NodeState.EXPANDED, base.state());
        assertEquals(List.of("Base", "Root"), names(tree));
        assertEquals(1, tree.rows().get(1).depth());

        tree.collapse(base);
        assertEquals(List.of("Base"), names(tree));
        assertTrue(tree.expand(base).isEmpty(), "a loaded node is shown again without another request");
        assertEquals(TypeTree.NodeState.EXPANDED, base.state());
    }

    @Test
    void anAnswerFromAnEarlierDirectionIsDropped() {
        TypeTree tree = new TypeTree();
        long stale = tree.begin("Target", CARET, TypeTree.Direction.SUPERTYPES);
        long current = tree.begin("Target", CARET, TypeTree.Direction.SUBTYPES);

        tree.receiveRoot(stale, levelOf(site("Base")));
        assertEquals(TypeTree.Status.LOADING, tree.status());
        assertTrue(tree.rows().isEmpty());

        tree.receiveRoot(current, levelOf(site("Impl")));
        assertEquals(List.of("Impl"), names(tree));
    }

    @Test
    void anEmptyLevelAndAFailedExpansionSayWhy() {
        TypeTree tree = new TypeTree();
        tree.receiveRoot(tree.begin("Target", CARET, TypeTree.Direction.SUBTYPES), levelOf());
        assertEquals(TypeTree.Status.EMPTY, tree.status());

        tree.receiveRoot(tree.begin("Target", CARET, TypeTree.Direction.SUPERTYPES), levelOf(site("Base")));
        TypeTree.Node base = tree.rows().getFirst().node();
        TypeTree.Expansion expansion = tree.expand(base).orElseThrow();
        tree.receiveChildren(expansion, failed("failed", "the server stopped answering"));
        assertEquals(TypeTree.NodeState.FAILED, base.state());
        assertEquals("failed: the server stopped answering", base.note());
    }

    @Test
    void anUnavailableProviderIsReportedApartFromAFailedRequest() {
        TypeTree tree = new TypeTree();
        tree.receiveRoot(tree.begin("Target", CARET, TypeTree.Direction.SUPERTYPES),
                failed("unavailable", "no type hierarchy provider"));
        assertEquals(TypeTree.Status.UNAVAILABLE, tree.status());
        assertEquals("no type hierarchy provider", tree.reason());

        tree.receiveRoot(tree.begin("Target", CARET, TypeTree.Direction.SUPERTYPES),
                failed("failed", "boom"));
        assertEquals(TypeTree.Status.FAILED, tree.status());
        assertTrue(tree.rows().isEmpty());
    }

    private static TypeSite site(String name) {
        return new TypeSite(name, "pkg", new SourcePosition(Path.of(name + ".java"), 0, 0));
    }

    private static CapabilityResult<List<TypeSite>> levelOf(TypeSite... sites) {
        return CapabilityResult.ok(List.of(sites));
    }

    private static CapabilityResult<List<TypeSite>> failed(String reason, String detail) {
        return CapabilityResult.failed(new CapabilityFailure(reason, detail));
    }

    private static List<String> names(TypeTree tree) {
        return tree.rows().stream().map(row -> row.node().site().symbol()).toList();
    }
}
