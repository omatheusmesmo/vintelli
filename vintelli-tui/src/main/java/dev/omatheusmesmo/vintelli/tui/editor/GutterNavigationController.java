package dev.omatheusmesmo.vintelli.tui.editor;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.DocumentSymbol;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.Location;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.MethodSignature;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability.SourcePosition;

/**
 * Finds which declarations of the open file override, implement or are implemented. The editor reports each frame the
 * document and its visible rows through {@link #observe}. One virtual thread per document text reads the outline once
 * the debounce time has passed and then looks up, one at a time, the declarations that are still on screen; rows that
 * scrolled away are not asked about. Answers reach the render thread through {@code deliver} and are kept per document
 * revision, so an unchanged file is not asked again and an edit drops everything that was asked for the old text. A
 * failed request is retried after a backoff, a few times.
 */
public final class GutterNavigationController {

    static final Duration DEBOUNCE = Duration.ofMillis(300);
    static final Duration RETRY_BACKOFF = Duration.ofSeconds(2);
    private static final int MAX_ATTEMPTS = 3;
    private static final int CACHED_FILES = 16;
    private static final int CLASS = 5;
    private static final int METHOD = 6;
    private static final int ENUM = 10;
    private static final int INTERFACE = 11;
    private static final int STRUCT = 23;
    private static final Pattern HIDDEN = Pattern.compile("\\b(private|static)\\b");
    private static final Pattern FINAL = Pattern.compile("\\bfinal\\b");

    /**
     * The navigation marker of one row.
     *
     * @param symbol the name of the declaration
     * @param supers the declarations it overrides or implements
     * @param implementations the declarations that override or implement it
     */
    public record Marker(String symbol, List<Location> supers, List<Location> implementations) {

        String glyph(boolean ascii) {
            if (!supers.isEmpty() && !implementations.isEmpty()) {
                return ascii ? "x" : "↕";
            }
            if (!supers.isEmpty()) {
                return ascii ? "^" : "↑";
            }
            return ascii ? "v" : "↓";
        }

        private Marker merge(Marker other) {
            List<Location> up = new ArrayList<>(supers);
            up.addAll(other.supers);
            List<Location> down = new ArrayList<>(implementations);
            down.addAll(other.implementations);
            return new Marker(symbol, List.copyOf(up), List.copyOf(down));
        }
    }

    private final Supplier<NavigationCapability> navigation;
    private final BuiltinEditor editor;
    private final Consumer<Runnable> deliver;
    private final Consumer<Marker> opener;
    private final Duration debounce;
    private final LongSupplier clock;
    private final Map<Path, Outline> outlines = new LinkedHashMap<>(CACHED_FILES, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Path, Outline> eldest) {
            return size() > CACHED_FILES;
        }
    };
    private Outline active;
    private Set<Integer> visible = Set.of();

    /**
     * @param navigation the provider that serves the lookups, or null while none is available
     * @param deliver hands an update to the render thread, which applies it on its next pass
     * @param opener follows a marker the user clicked
     */
    public GutterNavigationController(Supplier<NavigationCapability> navigation, BuiltinEditor editor,
            Consumer<Runnable> deliver, Consumer<Marker> opener) {
        this(navigation, editor, deliver, opener, DEBOUNCE, System::nanoTime);
    }

    GutterNavigationController(Supplier<NavigationCapability> navigation, BuiltinEditor editor,
            Consumer<Runnable> deliver, Consumer<Marker> opener, Duration debounce, LongSupplier clock) {
        this.navigation = navigation;
        this.editor = editor;
        this.deliver = deliver;
        this.opener = opener;
        this.debounce = debounce;
        this.clock = clock;
    }

    void observe(EditorDocument document, Set<Integer> visibleRows) {
        synchronized (editor) {
            if (!document.file().toString().endsWith(".java")) {
                active = null;
                return;
            }
            Outline outline = outlines.get(document.file());
            if (outline == null || !outline.describes(document)) {
                outline = new Outline(document);
                outlines.put(document.file(), outline);
            }
            active = outline;
            visible = visibleRows;
            if (!outline.running && outline.hasWork()) {
                outline.running = true;
                start(outline);
            }
        }
    }

    Optional<Marker> marker(EditorDocument document, int row) {
        synchronized (editor) {
            Outline outline = outlines.get(document.file());
            return outline == null || !outline.describes(document) ? Optional.empty()
                    : Optional.ofNullable(outline.markers.get(row));
        }
    }

    void open(Marker marker) {
        opener.accept(marker);
    }

    private void start(Outline outline) {
        boolean rest = outline.declarations == null;
        Thread.ofVirtual().name("vintelli-gutter-navigation").start(() -> {
            if (rest) {
                try {
                    Thread.sleep(debounce);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            run(outline);
        });
    }

    private void run(Outline outline) {
        while (true) {
            boolean readOutline;
            Declaration next;
            synchronized (editor) {
                readOutline = outline.declarations == null;
                next = isCurrent(outline) && !readOutline ? outline.next() : null;
                if (!isCurrent(outline) || !readOutline && next == null) {
                    outline.running = false;
                    return;
                }
            }
            NavigationCapability provider = navigation.get();
            if (readOutline) {
                if (!readOutline(outline, provider)) {
                    return;
                }
            } else {
                resolve(outline, next, provider);
            }
        }
    }

    private boolean readOutline(Outline outline, NavigationCapability provider) {
        CapabilityResult<List<DocumentSymbol>> symbols = ask(provider,
                found -> found.documentSymbols(outline.document.file()));
        synchronized (editor) {
            if (symbols instanceof CapabilityResult.Ok<List<DocumentSymbol>> ok) {
                List<Declaration> declarations = new ArrayList<>();
                collect(outline.document, ok.value(), null, declarations);
                outline.declarations = declarations;
                return true;
            }
            outline.outlineFailed();
            outline.running = false;
            return false;
        }
    }

    private void resolve(Outline outline, Declaration declaration, NavigationCapability provider) {
        SourcePosition position = new SourcePosition(outline.document.file(), declaration.row, declaration.column);
        CapabilityResult<List<Location>> up = CapabilityResult.ok(List.of());
        if (declaration.type) {
            up = ask(provider, found -> found.superTypes(position));
        } else if (declaration.up) {
            SourcePosition owner = new SourcePosition(outline.document.file(), declaration.ownerRow,
                    declaration.ownerColumn);
            up = ask(provider, found -> found.superMethods(owner, declaration.signature));
        }
        CapabilityResult<List<Location>> down = declaration.down
                ? ask(provider, found -> found.implementations(position))
                : CapabilityResult.ok(List.of());
        List<Location> supers = found(up);
        List<Location> implementations = found(down).stream()
                .filter(location -> !isDeclaration(location, position))
                .toList();
        boolean retry = transientFailure(up) || transientFailure(down);
        deliver.accept(() -> receive(outline, declaration,
                new Marker(declaration.signature.name(), supers, implementations), retry));
    }

    private void receive(Outline outline, Declaration declaration, Marker marker, boolean retry) {
        synchronized (editor) {
            if (retry) {
                outline.failed(declaration);
            } else if (!marker.supers().isEmpty() || !marker.implementations().isEmpty()) {
                outline.markers.merge(declaration.row, marker, Marker::merge);
            }
        }
    }

    private boolean isCurrent(Outline outline) {
        return active == outline && editor.document() == outline.document && outline.describes(outline.document);
    }

    private static boolean isDeclaration(Location location, SourcePosition position) {
        return location.externalUri().isEmpty() && location.line() == position.line()
                && location.filePath().toAbsolutePath().normalize()
                        .equals(position.filePath().toAbsolutePath().normalize());
    }

    private static List<Location> found(CapabilityResult<List<Location>> result) {
        return result instanceof CapabilityResult.Ok<List<Location>> ok ? ok.value() : List.of();
    }

    private static boolean transientFailure(CapabilityResult<?> result) {
        return result.failureOf().map(CapabilityFailure::reason)
                .filter(reason -> !reason.equals("not-supported") && !reason.equals("not-advertised"))
                .isPresent();
    }

    private static <T> CapabilityResult<T> ask(NavigationCapability provider,
            Function<NavigationCapability, CapabilityResult<T>> request) {
        if (provider == null) {
            return CapabilityResult.failed(new CapabilityFailure("unavailable", "no navigation provider"));
        }
        try {
            return request.apply(provider);
        } catch (RuntimeException failure) {
            String reason = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            return CapabilityResult.failed(new CapabilityFailure("failed", reason));
        }
    }

    private static void collect(EditorDocument document, List<DocumentSymbol> symbols, DocumentSymbol owner,
            List<Declaration> result) {
        for (DocumentSymbol symbol : symbols) {
            boolean type = symbol.kind() == CLASS || symbol.kind() == INTERFACE || symbol.kind() == ENUM
                    || symbol.kind() == STRUCT;
            int row = symbol.selectionStartLine();
            if (row >= 0 && row < document.lineCount()) {
                String line = document.documentLine(row);
                if (type) {
                    boolean extensible = (symbol.kind() == CLASS || symbol.kind() == INTERFACE)
                            && !FINAL.matcher(line).find();
                    result.add(new Declaration(row, symbol.selectionStartColumn(), true, true, extensible,
                            row, symbol.selectionStartColumn(), new MethodSignature(symbol.name(), 0)));
                } else if (symbol.kind() == METHOD && owner != null && !HIDDEN.matcher(line).find()) {
                    result.add(new Declaration(row, symbol.selectionStartColumn(), false, true,
                            !FINAL.matcher(line).find(), owner.selectionStartLine(), owner.selectionStartColumn(),
                            MethodSignature.of(symbol.name())));
                }
            }
            collect(document, symbol.children(), type ? symbol : owner, result);
        }
    }

    private record Declaration(int row, int column, boolean type, boolean up, boolean down, int ownerRow,
            int ownerColumn, MethodSignature signature) {
    }

    private final class Outline {

        private final EditorDocument document;
        private final long revision;
        private final Map<Integer, Marker> markers = new HashMap<>();
        private final Map<Declaration, Integer> attempts = new HashMap<>();
        private final Map<Declaration, Long> retryAt = new HashMap<>();
        private final Set<Declaration> asked = new HashSet<>();
        private List<Declaration> declarations;
        private int outlineAttempts;
        private long outlineRetryAt;
        private boolean running;

        private Outline(EditorDocument document) {
            this.document = document;
            this.revision = document.textRevision();
        }

        private boolean describes(EditorDocument candidate) {
            return candidate == document && candidate.textRevision() == revision;
        }

        private boolean hasWork() {
            if (declarations == null) {
                return outlineAttempts == 0
                        || outlineAttempts < MAX_ATTEMPTS && clock.getAsLong() - outlineRetryAt >= 0;
            }
            return declarations.stream().anyMatch(this::due);
        }

        private boolean due(Declaration declaration) {
            Long at = retryAt.get(declaration);
            return visible.contains(declaration.row) && !asked.contains(declaration)
                    && (at == null || clock.getAsLong() - at >= 0);
        }

        private Declaration next() {
            Declaration found = declarations.stream().filter(this::due).findFirst().orElse(null);
            if (found != null) {
                asked.add(found);
            }
            return found;
        }

        private void outlineFailed() {
            outlineAttempts++;
            outlineRetryAt = clock.getAsLong() + RETRY_BACKOFF.toNanos();
        }

        private void failed(Declaration declaration) {
            if (attempts.merge(declaration, 1, Integer::sum) < MAX_ATTEMPTS) {
                asked.remove(declaration);
                retryAt.put(declaration, clock.getAsLong() + RETRY_BACKOFF.toNanos());
            }
        }
    }
}
