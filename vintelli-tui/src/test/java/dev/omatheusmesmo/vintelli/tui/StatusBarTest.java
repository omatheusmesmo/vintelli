package dev.omatheusmesmo.vintelli.tui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityStatus;
import dev.omatheusmesmo.vintelli.api.idea.IdeaMcpConnection;
import dev.omatheusmesmo.vintelli.api.statusbar.CapabilityStatusWidgets;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityType;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.statusbar.StatusBarWidget;
import dev.omatheusmesmo.vintelli.tui.StatusBarLayout.Segment;
import dev.omatheusmesmo.vintelli.tui.icons.FileIcons;
import dev.omatheusmesmo.vintelli.tui.icons.FileIconsFixture;
import dev.omatheusmesmo.vintelli.tui.icons.IconMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StatusBarTest {

    private static final Path ROOT = Path.of("work", "vintelli");
    private static final StatusBar.Glyphs UNICODE = new StatusBar.Glyphs(true, IconMode.NERD);
    private static final StatusBar.Glyphs ASCII = new StatusBar.Glyphs(false, IconMode.ASCII);

    @Test
    void compactsTheShellMessageToTheKnownStates() {
        assertEquals("Ready", StatusBar.compactShell("Vintelli ready | IDEA MCP: disconnected"));
        assertEquals("Ready", StatusBar.compactShell("Project files loaded"));
        assertEquals("Loading", StatusBar.compactShell("Loading project files..."));
        assertEquals("No files", StatusBar.compactShell("No project files found"));
        assertEquals("Project files unavailable", StatusBar.compactShell("Project files unavailable"));
        assertEquals("Tool window: Run", StatusBar.compactShell("Tool window: Run"));
    }

    @Test
    void truncatesAnUnknownShellMessageToEightCells() {
        assertEquals("Saved t…", StatusBar.compactShell("Saved to disk"));
    }

    @Test
    void compactsAStateMessageToTheHeadThatEndsWithTheStateWord() {
        assertEquals("Version control unavailable",
                StatusBar.compactShell("Version control unavailable: Git executable not found"));
        assertEquals("Debug unavailable",
                StatusBar.compactShell("Debug unavailable: Select an available run configuration first"));
        assertEquals("Dependency graph: Offline",
                StatusBar.compactShell("Dependency graph: Offline, metadata incomplete"));
    }

    @Test
    void compactsAKeyedMessageToItsLabel() {
        assertEquals("Keymap", StatusBar.compactShell("Keymap: intellij"));
        assertEquals("Keymap", StatusBar.compactShell("Keymap:intellij"));
    }

    @Test
    void drawsTheShellMessageAloneAndNoBreadcrumbWhileInputIsBlocking() {
        StatusBar bar = new StatusBar(() -> "Vintelli ready | IDEA MCP: disconnected", () -> true, null, null,
                List.of(), UNICODE, () -> StatusBar.Navigation.NONE);

        assertEquals(List.of(), bar.left());
        assertEquals(List.of(new Segment(StatusBarLayout.MESSAGE_ID, 80, "Vintelli ready", "Ready")), bar.right());
    }

    @Test
    void leftSegmentsRankTheFileAboveItsAncestorsAndBelowNothingElse() {
        StatusBar bar = new StatusBar(() -> "Ready", () -> false, null, null, List.of(), UNICODE,
                () -> new StatusBar.Navigation(List.of(
                        new StatusBar.Breadcrumb("vintelli", ROOT, -1),
                        new StatusBar.Breadcrumb("src", ROOT.resolve("src"), -1),
                        new StatusBar.Breadcrumb("Main.java", ROOT.resolve("src").resolve("Main.java"), -1),
                        new StatusBar.Breadcrumb("run", ROOT.resolve("src").resolve("Main.java"), 9)),
                        3, false));

        List<Segment> left = bar.left();

        assertEquals(List.of("crumb-0", "crumb-1", "crumb-2", "crumb-3"), ids(left));
        assertEquals(10, left.get(0).priority());
        assertEquals(11, left.get(1).priority());
        assertEquals(90, left.get(2).priority());
        assertEquals(60, left.get(3).priority());
    }

    @Test
    void breadcrumbSegmentsStartAtTheRootAndExtendByOnePartEach() {
        List<StatusBar.Breadcrumb> segments = StatusBar.pathBreadcrumbs(ROOT, Path.of("src", "Main.java"));

        assertEquals(List.of("vintelli", "src", "Main.java"), labels(segments));
        assertEquals(ROOT, segments.get(0).path());
        assertEquals(ROOT.resolve("src"), segments.get(1).path());
        assertEquals(ROOT.resolve("src").resolve("Main.java"), segments.get(2).path());
        assertTrue(segments.stream().allMatch(segment -> segment.line() == -1));
    }

    @Test
    void theFileBreadcrumbLeadsWithItsIconInEachFaceAndTheAncestorsHaveNone(@TempDir Path configDirectory) {
        assertEquals(List.of("vintelli", "src", " Main.java"),
                breadcrumbTexts(FileIconsFixture.resolved(IconMode.NERD, configDirectory), IconMode.NERD));
        assertEquals(List.of("vintelli", "src", "J Main.java"),
                breadcrumbTexts(FileIconsFixture.resolved(IconMode.ASCII, configDirectory), IconMode.ASCII));
    }

    private static List<String> breadcrumbTexts(FileIcons icons, IconMode mode) {
        List<StatusBar.Breadcrumb> crumbs = StatusBar.pathBreadcrumbs(ROOT, Path.of("src", "Main.java"),
                icons.iconFor("Main.java"));
        StatusBar bar = new StatusBar(() -> "Ready", () -> false, null, null, List.of(),
                new StatusBar.Glyphs(true, mode), () -> new StatusBar.Navigation(crumbs, crumbs.size() - 1, false));
        return bar.left().stream().map(Segment::text).toList();
    }

    @Test
    void symbolBreadcrumbsKeepOnlyTypesAndCallablesAndOpenTheirLine() {
        Path file = ROOT.resolve("Main.java");
        List<NavigationCapability.DocumentSymbol> containing = List.of(
                symbol("Main", 5, 3),
                symbol("field", 8, 4),
                symbol("run", 6, 9));

        List<StatusBar.Breadcrumb> segments = StatusBar.symbolBreadcrumbs(file, containing);

        assertEquals(List.of(new StatusBar.Breadcrumb("Main", file, 3), new StatusBar.Breadcrumb("run", file, 9)),
                segments);
    }

    @Test
    void symbolBreadcrumbsKeepAnEnclosingEnum() {
        Path file = ROOT.resolve("Main.java");

        List<StatusBar.Breadcrumb> segments = StatusBar.symbolBreadcrumbs(file,
                List.of(symbol("Mode", 10, 3), symbol("on()", 6, 6)));

        assertEquals(List.of("Mode", "on()"), segments.stream().map(StatusBar.Breadcrumb::label).toList());
    }

    @Test
    void providerTextNamesTheProviderAndTheUnavailableReason() {
        CapabilityStatus available = CapabilityStatus.available(CapabilityType.RUN, "local", "config", List.of());
        CapabilityStatus unavailable = CapabilityStatus.unavailable(CapabilityType.TERMINAL, "pty is missing");

        assertEquals("Run: local (config)", StatusBar.providerText(available));
        assertEquals("Terminal: unavailable: pty is missing", StatusBar.providerText(unavailable));
    }

    @Test
    void theIndicatorAppearsOnlyWhileACapabilityHasNoHealthyProvider() {
        StatusBar healthy = bar(UNICODE, List.of(
                CapabilityStatus.available(CapabilityType.RUN, "local", "config", List.of())));
        StatusBar degraded = bar(UNICODE, List.of(
                CapabilityStatus.available(CapabilityType.RUN, "local", "config", List.of()),
                CapabilityStatus.unavailable(CapabilityType.TERMINAL, "pty is missing")));

        assertFalse(ids(healthy.right()).contains(StatusBar.PROVIDERS_ID), ids(healthy.right()).toString());
        assertEquals(StatusBar.PROVIDERS_ID, degraded.right().get(0).id());
        assertEquals("⚠ 1 provider degraded: Terminal", degraded.right().get(0).text());
        assertEquals("⚠ 1 degraded", degraded.right().get(0).shortText());
    }

    @Test
    void theIndicatorPluralizesAndUsesAsciiWithoutUnicode() {
        StatusBar bar = bar(ASCII, List.of(
                CapabilityStatus.unavailable(CapabilityType.TERMINAL, "pty is missing"),
                CapabilityStatus.unavailable(CapabilityType.RUN, "no runner")));

        assertEquals("! 2 providers degraded: Terminal, Run", bar.right().get(0).text());
    }

    @Test
    void theIndicatorNamesTwoCapabilitiesAndCountsTheRestSoItFitsAnEightyColumnRow() {
        StatusBar bar = bar(UNICODE, List.of(
                CapabilityStatus.unavailable(CapabilityType.TERMINAL, "pty is missing"),
                CapabilityStatus.unavailable(CapabilityType.RUN, "no runner"),
                CapabilityStatus.unavailable(CapabilityType.DIAGNOSTICS, "no server"),
                CapabilityStatus.unavailable(CapabilityType.HOVER, "no server"),
                CapabilityStatus.unavailable(CapabilityType.RENAME, "no server")));

        String text = bar.right().get(0).text();

        assertEquals("⚠ 5 providers degraded: Terminal, Run +3", text);
        assertTrue(text.length() < 50, text);
    }

    @Test
    void providerLinesListEveryCapabilityWithItsContributedWidgets() {
        CapabilityStatus run = CapabilityStatus.available(CapabilityType.RUN, "local", "config", List.of());
        CapabilityStatus vcs = CapabilityStatus.available(CapabilityType.VERSION_CONTROL, "git", "repo", List.of());
        FixedStatusRegistry registry = new FixedStatusRegistry(List.of(
                new CapabilityStatusWidgets(run, List.of()),
                new CapabilityStatusWidgets(vcs, List.of(new StatusBarWidget("vcs-branch", 7, "Branch: main", "x")))));
        StatusBar bar = new StatusBar(() -> "Ready", () -> false, registry, null, List.of(), ASCII,
                () -> StatusBar.Navigation.NONE);

        assertEquals(List.of("Run: local (config)", "VCS: git (repo)", "Branch: main"), bar.providerLines());
    }

    @Test
    void theReadOnlyLockUsesTheNerdGlyphOnlyWithTheNerdFace() {
        assertEquals("", UNICODE.readOnly());
        assertEquals("Read-only", ASCII.readOnly());
        assertEquals(" > ", ASCII.divider());
        assertEquals(" › ", UNICODE.divider());
    }

    @Test
    void hidesTheIdeaSegmentWhenTheEndpointIsNotConfigured() {
        StatusBar bar = new StatusBar(() -> "Ready", () -> false, null, null, List.of(), UNICODE,
                () -> StatusBar.Navigation.NONE, IdeaStatusBadge.of(Optional.empty(),
                        reporting("CONNECTED", "reachable"), () -> 0L, Runnable::run));

        assertEquals(List.of(new Segment(StatusBarLayout.MESSAGE_ID, 80, "Ready", "Ready")), bar.right());
    }

    @Test
    void hidesTheIdeaSegmentWhileInputIsBlocking() {
        StatusBar bar = new StatusBar(() -> "Ready", () -> true, null, null, List.of(), UNICODE,
                () -> StatusBar.Navigation.NONE, IdeaStatusBadge.of(Optional.of("http://127.0.0.1:9/stream"),
                        reporting("CONSENT_PENDING", "approve"), () -> 0L, Runnable::run));

        assertEquals(List.of(new Segment(StatusBarLayout.MESSAGE_ID, 80, "Ready", "Ready")), bar.right());
    }

    @Test
    void showsEachConnectionStateAsAShortDimOrWarningSegmentWithoutRawDetail() {
        String[][] expected = {
                {"CONNECTED", IdeaStatusBadge.ID, "IDEA: connected"},
                {"DISCONNECTED", IdeaStatusBadge.ID, "IDEA: disconnected"},
                {"UNREACHABLE", IdeaStatusBadge.WARNING_ID, "IDEA: unreachable"},
                {"AUTH_REQUIRED", IdeaStatusBadge.WARNING_ID, "IDEA: auth required"},
                {"CONSENT_PENDING", IdeaStatusBadge.WARNING_ID, "IDEA: consent pending"},
                {"ENDPOINT_NOT_FOUND", IdeaStatusBadge.WARNING_ID, "IDEA: endpoint not found"},
                {"TIMEOUT", IdeaStatusBadge.WARNING_ID, "IDEA: timeout"},
                {"ERROR", IdeaStatusBadge.WARNING_ID, "IDEA: error"},
        };
        String rawDetail = "java.net.ConnectException: Connection refused to 127.0.0.1:9";
        for (String[] row : expected) {
            StatusBar bar = new StatusBar(() -> "Ready", () -> false, null, null, List.of(), UNICODE,
                    () -> StatusBar.Navigation.NONE, IdeaStatusBadge.of(Optional.of("http://127.0.0.1:9/stream"),
                            reporting(row[0], rawDetail), () -> 0L, Runnable::run));

            Segment idea = bar.right().stream().filter(segment -> segment.id().startsWith("idea"))
                    .findFirst().orElseThrow();

            assertEquals(row[1], idea.id(), row[0]);
            assertEquals(row[2], idea.text(), row[0]);
        }
    }

    private static IdeaMcpConnection reporting(String state, String detail) {
        return new IdeaMcpConnection() {
            @Override
            public Snapshot connectionStatus() {
                return new Snapshot(state, detail);
            }

            @Override
            public Snapshot reconnectFromUserAction() {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static StatusBar bar(StatusBar.Glyphs glyphs, List<CapabilityStatus> statuses) {
        return new StatusBar(() -> "Ready", () -> false, new FixedStatusRegistry(
                statuses.stream().map(status -> new CapabilityStatusWidgets(status, List.of())).toList()),
                null, List.of(), glyphs, () -> StatusBar.Navigation.NONE);
    }

    private static List<String> labels(List<StatusBar.Breadcrumb> segments) {
        return segments.stream().map(StatusBar.Breadcrumb::label).toList();
    }

    private static List<String> ids(List<Segment> segments) {
        return segments.stream().map(Segment::id).toList();
    }

    private static NavigationCapability.DocumentSymbol symbol(String name, int kind, int line) {
        return new NavigationCapability.DocumentSymbol(name, kind, line, 0, line, 0, line, 0, line, 0, List.of());
    }
}
