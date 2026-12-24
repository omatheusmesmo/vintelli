package dev.omatheusmesmo.vintelli.tui;

import dev.omatheusmesmo.vintelli.api.capability.CapabilityFailure;
import dev.omatheusmesmo.vintelli.api.capability.CapabilityResult;
import dev.omatheusmesmo.vintelli.api.capability.NavigationCapability;
import dev.omatheusmesmo.vintelli.tui.editor.QuickDefinition;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * Turns the definition locations of a position into the sources the Quick Definition popup shows. It blocks on the
 * language server and on the disk, so it runs off the render thread. A file of the project is read as the editor
 * holds it or through the read file capability; a file outside the project, such as a decompiled library source, is
 * read directly because the capability is confined to the project; a source that is not a file is asked to the
 * provider. The declaration is the range of the document symbol whose name is on the target line, else
 * {@value #FALLBACK_LINES} lines from that line.
 */
final class QuickDefinitionLoader {

    static final int FALLBACK_LINES = 20;
    private static final long MAX_EXTERNAL_BYTES = 2L * 1024 * 1024;
    static final String NO_DEFINITION = "No definition found: the language server returned no source location "
            + "(library and JDK symbols need their sources)";

    /** The sources found, or the reason there is none. */
    record Outcome(List<QuickDefinition.Target> targets, String problem) {
    }

    private final Path projectRoot;
    private final Function<Path, Optional<String>> sourceText;

    QuickDefinitionLoader(Path projectRoot, Function<Path, Optional<String>> sourceText) {
        this.projectRoot = projectRoot.toAbsolutePath().normalize();
        this.sourceText = sourceText;
    }

    Outcome load(NavigationCapability provider, NavigationCapability.SourcePosition position) {
        try {
            CapabilityResult<List<NavigationCapability.Location>> found = provider.definition(position);
            if (!(found instanceof CapabilityResult.Ok<List<NavigationCapability.Location>> ok)) {
                return failed(reasonOf(found.failureOf().orElseThrow()));
            }
            return sourcesOf(provider, ok.value());
        } catch (RuntimeException failure) {
            return failed("Quick Definition failed: " + failure.getMessage());
        }
    }

    /** The sources of locations that are already resolved, with the same blocking reads as {@link #load}. */
    Outcome sourcesOf(NavigationCapability provider, List<NavigationCapability.Location> locations) {
        try {
            List<QuickDefinition.Target> targets = new ArrayList<>();
            String problem = NO_DEFINITION;
            for (NavigationCapability.Location location : locations) {
                CapabilityResult<String> text = textOf(provider, location);
                if (text instanceof CapabilityResult.Ok<String> source) {
                    targets.add(targetOf(provider, location, source.value()));
                } else {
                    problem = "Quick Definition cannot read " + nameOf(location) + ": "
                            + reasonOf(text.failureOf().orElseThrow());
                }
            }
            return new Outcome(List.copyOf(targets), targets.isEmpty() ? problem : "");
        } catch (RuntimeException failure) {
            return failed("Quick Definition failed: " + failure.getMessage());
        }
    }

    /** Whether the editor can open the file: its real location is inside the project. */
    boolean insideProject(Path file) {
        return realPath(file).startsWith(realPath(projectRoot));
    }

    private static Path realPath(Path file) {
        try {
            return file.toRealPath();
        } catch (IOException unresolvable) {
            return file.toAbsolutePath().normalize();
        }
    }

    private static Outcome failed(String problem) {
        return new Outcome(List.of(), problem);
    }

    private static String reasonOf(CapabilityFailure failure) {
        return failure.detail().isBlank() ? failure.reason() : failure.reason() + ": " + failure.detail();
    }

    private CapabilityResult<String> textOf(NavigationCapability provider, NavigationCapability.Location location) {
        if (!location.externalUri().isEmpty()) {
            return provider.externalSource(location);
        }
        Path file = location.filePath();
        Optional<String> text = sourceText.apply(file);
        if (text.isEmpty() && !insideProject(file) && !file.toAbsolutePath().normalize().startsWith(projectRoot)) {
            text = readOutsideProject(file);
        }
        return text.map(CapabilityResult::ok).orElseGet(() -> CapabilityResult.failed(
                new CapabilityFailure("the file is not readable", file.toString())));
    }

    private static Optional<String> readOutsideProject(Path file) {
        try {
            if (!file.isAbsolute() || !Files.isRegularFile(file) || Files.size(file) > MAX_EXTERNAL_BYTES) {
                return Optional.empty();
            }
            return Optional.of(Files.readString(file));
        } catch (IOException unreadable) {
            return Optional.empty();
        }
    }

    private QuickDefinition.Target targetOf(NavigationCapability provider, NavigationCapability.Location location,
            String text) {
        List<String> lines = text.lines().toList();
        int last = Math.max(0, lines.size() - 1);
        int line = Math.clamp(location.line(), 0, last);
        int start = line;
        int end = line + FALLBACK_LINES - 1;
        Optional<NavigationCapability.DocumentSymbol> declaration = declaration(provider, location);
        if (declaration.isPresent()) {
            start = Math.clamp(declaration.get().startLine(), 0, last);
            end = declaration.get().endLine();
        }
        end = Math.clamp(end, start, last);
        List<String> shown = lines.isEmpty() ? List.of("") : lines.subList(start, end + 1);
        return new QuickDefinition.Target(location.filePath(), location.externalUri(), location.line(),
                nameOf(location) + ":" + (location.line() + 1), shown);
    }

    private static Optional<NavigationCapability.DocumentSymbol> declaration(NavigationCapability provider,
            NavigationCapability.Location location) {
        if (!location.externalUri().isEmpty()) {
            return Optional.empty();
        }
        CapabilityResult<List<NavigationCapability.DocumentSymbol>> symbols =
                provider.documentSymbols(location.filePath());
        if (symbols instanceof CapabilityResult.Ok<List<NavigationCapability.DocumentSymbol>> ok) {
            return declaredOn(ok.value(), location.line());
        }
        return Optional.empty();
    }

    private static Optional<NavigationCapability.DocumentSymbol> declaredOn(
            List<NavigationCapability.DocumentSymbol> symbols, int line) {
        for (NavigationCapability.DocumentSymbol symbol : symbols) {
            Optional<NavigationCapability.DocumentSymbol> nested = declaredOn(symbol.children(), line);
            if (nested.isPresent()) {
                return nested;
            }
            if (symbol.selectionStartLine() == line) {
                return Optional.of(symbol);
            }
        }
        return Optional.empty();
    }

    private static String nameOf(NavigationCapability.Location location) {
        String uri = location.externalUri();
        if (uri.isEmpty()) {
            Path name = location.filePath().getFileName();
            return name == null ? location.filePath().toString() : name.toString();
        }
        int query = uri.indexOf('?');
        String path = query < 0 ? uri : uri.substring(0, query);
        return path.substring(path.lastIndexOf('/') + 1);
    }
}
