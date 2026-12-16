package org.openmodelica.crml.lsp.analysis;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.lsp4j.CompletionList;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.LocationLink;
import org.eclipse.lsp4j.Position;
import org.openmodelica.crml.compiler.crmlcv2.TransformationContext;
import org.openmodelica.crml.compiler.crmlcv2.TranslationResult;
import org.openmodelica.crml.compiler.crmlcv2.templates.Transformer;
import org.openmodelica.crml.language.workspace.CrmlDiagnostic;
import org.openmodelica.crml.language.workspace.CrmlResource;
import org.openmodelica.crml.language.workspace.CrmlWorkspace;
import org.openmodelica.crml.language.workspace.RootHeader;
import org.openmodelica.crml.language.workspace.SourceMap;
import org.openmodelica.crml.lsp.document.ParsedDocument;
import org.openmodelica.crml.lsp.features.completion.CompletionEngine;
import org.openmodelica.crml.lsp.features.definition.Definitions;
import org.openmodelica.crml.lsp.features.diagnostics.Diagnostics;
import org.openmodelica.crml.lsp.features.externals.Externals;
import org.openmodelica.crml.lsp.features.hover.Hovers;
import org.openmodelica.crml.lsp.features.translation.Translations;
import org.openmodelica.crml.lsp.packages.Packages;
import org.openmodelica.crml.lsp.scope.ScopeSnapshot;
import org.openmodelica.crml.model.metamodel.Library;
import org.openmodelica.crml.model.metamodel.Model;

/**
 * Analyses the CRML documents of one group the way the compiler front end
 * does, in one {@link CrmlWorkspace} with the bundled libraries. Only the
 * object model is built (parse, build, link, resolve operator calls,
 * validate); nothing is translated but on request.
 *
 * <p>A group is a root package folder, or the default group of the documents
 * in no package (see {@link Groups}). A package group also loads every CRML
 * file of its package folders from disk, so a model sees the libraries of its
 * package whether they are open or not. The default group loads so the
 * loose files of the workspace folders: the CRML files in no package. An
 * open document's text replaces the file's, until it is closed.
 *
 * <p>The libraries are loaded and resolved once. Each analysis puts the
 * document's text under its URI, which costs nothing if it did not change, so
 * a model sees the libraries, and the other files of its group, by their
 * declared names. A document that others depend on is not reanalysed when it
 * changes: theirs is, the next time they change.
 *
 * <p>A bundled library can be open as a document too, read-only under its
 * {@link #LIBRARY_SCHEME} URI, e.g. after going to the definition of one of
 * its operators: it is answered from the library as loaded, never reloaded,
 * nor forgotten when it is closed, and its problems are not reported.
 *
 * <p>Not thread-safe: the server analyses on a single thread.
 */
public final class Analyzer {
    /** Where the bundled libraries are, relative to this class. */
    static final String LIBRARY_FOLDER = "libraries/";
    /** The bundled libraries, dependencies first. */
    static final List<String> LIBRARIES = Collections.unmodifiableList(List.of("ETL.crml", "FORML.crml"));
    /** The URI scheme of the bundled libraries, as diagnostics name them. */
    static final String LIBRARY_SCHEME = "crml-library";

    private final CrmlWorkspace workspace = new CrmlWorkspace();
    private final List<CrmlResource> libraries = new ArrayList<>();
    /** The root package folder of the group; null for the default group. */
    private final Path root;
    /** The workspace folders whose loose files the default group reads; empty for a package group. */
    private final List<Path> workspaceFolders;
    /**
     * By file: the URI its resource has, so that a file is loaded once
     * whether the server read it from disk or the client sent it, and the
     * two spell its URI differently (file:///c%3A/.. and file:///C:/..).
     */
    private final Map<Path, String> uris = new HashMap<>();
    /** By document: what was visible in its root the last time it had a DOM. */
    private final Map<String, ScopeSnapshot> lastScopes = new HashMap<>();

    /** The default group of no workspace folder: the bundled libraries and the documents put in it. */
    public Analyzer() {
        this(null, Collections.<Path>emptyList());
    }

    /**
     * The group of a root package folder: the bundled libraries and every
     * CRML file of its package folders, as they are on disk.
     *
     * @param root the root package folder; null for the default group
     */
    public Analyzer(Path root) {
        this(root, Collections.<Path>emptyList());
    }

    /**
     * The default group: the bundled libraries, the loose files of the
     * workspace folders (the CRML files in no package), as they are on disk,
     * and the documents put in it.
     */
    public static Analyzer loose(List<Path> workspaceFolders) {
        return new Analyzer(null, workspaceFolders);
    }

    private Analyzer(Path root, List<Path> workspaceFolders) {
        this.root = root;
        this.workspaceFolders = Collections.unmodifiableList(new ArrayList<>(workspaceFolders));
        for (String name : LIBRARIES) {
            libraries.add(workspace.load(URI.createURI(libraryUri(name)), read(name)));
        }
        workspace.resolve();
        // Documents are not told about these: they are the server's own.
        for (CrmlResource library : libraries) {
            for (Resource.Diagnostic problem : library.getErrors()) {
                System.err.println(CrmlDiagnostic.format(problem, CrmlDiagnostic.LocationStyle.FULL));
            }
        }
        if (root != null) {
            for (Path folder : Packages.packageFolders(root)) {
                for (Path file : Packages.crmlFiles(folder)) fileChanged(file);
            }
        } else {
            for (Path file : Packages.looseFiles(this.workspaceFolders)) fileChanged(file);
        }
    }

    /** The root package folder of the group; null for the default group. */
    Path root() {
        return root;
    }

    /**
     * True if the group reads a file from disk, whether it exists or not: a
     * CRML file of its package, or for the default group a loose file of its
     * workspace folders.
     */
    boolean inGroup(Path file) {
        if (file == null || file.getFileName() == null
            || !file.getFileName().toString().endsWith(Packages.CRML_EXTENSION)) return false;
        if (root == null) return Packages.isLoose(file, workspaceFolders);
        return root.equals(Packages.root(file.getParent()));
    }

    /**
     * Takes a file of the group as it is on disk now: loads it, or its new
     * text, or forgets it if it is gone. Not for a file open in the editor,
     * whose text is the editor's.
     *
     * @return true if something changed
     */
    boolean fileChanged(Path file) {
        String uri = uris.getOrDefault(file, Packages.uri(file));
        if (!inGroup(file) || !Files.isRegularFile(file)) {
            uris.remove(file);
            lastScopes.remove(uri);
            return workspace.remove(URI.createURI(uri)).changed();
        }
        String text;
        try {
            text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            System.err.println("Cannot read " + file + ": " + e);
            return false;
        }
        uris.put(file, uri);
        return workspace.put(URI.createURI(uri), text).changed();
    }

    /** The bundled libraries, as loaded; their problems are not reported to documents. */
    public List<CrmlResource> libraries() {
        return Collections.unmodifiableList(libraries);
    }

    /**
     * The problems of a document: its syntax errors, or, if it has none, what
     * building, linking and validating its object model found.
     *
     * @param uri the document's URI, as the client names it
     */
    public List<Diagnostic> diagnose(String uri, ParsedDocument document) {
        if (isLibrary(uri)) return new ArrayList<>();
        // Loaded even with syntax errors, so documents depending on it are
        // told it is broken rather than missing.
        CrmlResource resource = load(uri, document);
        if (!document.errors.isEmpty()) {
            return Diagnostics.syntax(document);
        }
        workspace.resolve(resource.getURI());
        if (resource.getRoot() != null) lastScopes.put(uri, ScopeSnapshot.at(resource.getRoot()));
        workspace.validate(resource);
        return Diagnostics.of(resource, document);
    }

    /**
     * The completion items at {@code position}. The document is analysed as
     * it is now: what is in scope comes from its DOM, partial if the text is
     * incomplete. If the text builds no DOM at all, what was in scope in its
     * root the last time it had one is used.
     *
     * @param documentation receives the documentation of the items, by the id in their data
     */
    public CompletionList complete(String uri, ParsedDocument document, Position position,
                                   CompletionEngine.ClientSupport support, Map<String, String> documentation) {
        CrmlResource resource = analysed(uri, document);
        if (resource == null) return new CompletionList(false, new ArrayList<>());
        return CompletionEngine.complete(document, position, scopeAt(uri, resource, document, position),
            dependable(resource), support, documentation, rootName(uri));
    }

    /**
     * The name a model or library in the file would have by convention: the
     * file's, as the compiler names the Modelica file after it (Speed.crml,
     * Speed.mo); null if it is no CRML name.
     */
    public static String rootName(String uri) {
        String file = URI.createURI(uri).lastSegment();
        if (file == null) return null;
        String name = file.endsWith(".crml") ? file.substring(0, file.length() - ".crml".length()) : file;
        name = URI.decode(name);
        return name.matches("[A-Za-z_][A-Za-z0-9_]*") ? name : null;
    }

    /**
     * What hovering at {@code position} shows; null if nothing. The document
     * is analysed as it is now, as for completion.
     *
     * @param markdown true if the client shows Markdown in hovers
     */
    public Hover hover(String uri, ParsedDocument document, Position position, boolean markdown) {
        CrmlResource resource = analysed(uri, document);
        return resource == null ? null : Hovers.at(resource, document, position, markdown);
    }

    /**
     * Where what is named at {@code position} is declared: in the document,
     * another open document or a bundled library; empty if nowhere, e.g. for
     * a built-in. The document is analysed as it is now, as for completion.
     */
    public List<LocationLink> definition(String uri, ParsedDocument document, Position position) {
        CrmlResource resource = analysed(uri, document);
        if (resource == null) return new ArrayList<>();
        return Definitions.at(resource, document, position, workspace,
            CrmlResource::getText);
    }

    /** The text of a bundled library, by its URI; null if it is not one. */
    public static String libraryText(String uri) {
        for (String name : LIBRARIES) {
            if (libraryUri(name).equals(uri)) return read(name);
        }
        return null;
    }

    /** True for the URI of a bundled library, e.g. crml-library:/ETL.crml. */
    static boolean isLibrary(String uri) {
        return uri != null && uri.startsWith(LIBRARY_SCHEME + ":");
    }

    private static String libraryUri(String name) {
        return LIBRARY_SCHEME + ":/" + name;
    }

    /**
     * Puts the document's text under its URI. If the file was loaded under
     * another spelling of its URI, e.g. from disk, that one is removed first.
     */
    private CrmlResource load(String uri, ParsedDocument document) {
        Path file = Packages.path(uri);
        if (file != null) {
            String known = uris.put(file, uri);
            if (known != null && !known.equals(uri)) {
                workspace.remove(URI.createURI(known));
                lastScopes.remove(known);
            }
        }
        return workspace.load(URI.createURI(uri), document.text);
    }

    /**
     * The document, loaded as it is now and resolved; a bundled library as it
     * was loaded (null if there is no such library).
     */
    private CrmlResource analysed(String uri, ParsedDocument document) {
        if (isLibrary(uri)) return resource(uri);
        CrmlResource resource = load(uri, document);
        workspace.resolve(resource.getURI());
        return resource;
    }

    /** As {@link #translate(String, ParsedDocument, String, String)}, for a client that does not say where it writes. */
    public Translations.Outcome translate(String uri, ParsedDocument document, String within) {
        return translate(uri, document, within, null);
    }

    /**
     * Translates the document to Modelica, if it is a model without errors,
     * as the compiler's command line does, but with the bundled libraries and
     * the files of the group in scope.
     *
     * @param within the package the generated class is placed in outside
     *     packages; empty or null for the top level
     * @param outputFolder the URI of the folder the Modelica file is written
     *     to; if it is a package folder, the class goes into that package
     * @return what to write, or why not, and the diagnostics of the document,
     *     those of the translation included
     */
    public Translations.Outcome translate(String uri, ParsedDocument document, String within, String outputFolder) {
        if (isLibrary(uri)) {
            return new Translations.Outcome(Translations.Result.refused(
                "This is a library bundled with the language server: only a model can be translated to Modelica."),
                new ArrayList<>());
        }
        Checked checked = check(uri, document, "model");
        if (checked.refusal != null) {
            return new Translations.Outcome(Translations.Result.refused(checked.refusal), checked.diagnostics);
        }
        CrmlResource resource = checked.resource;
        List<Diagnostic> diagnostics = checked.diagnostics;
        EObject root = resource.getRoot();
        if (!(root instanceof Model)) {
            RootHeader header = resource.getHeader();
            String what = header == null ? "The file" : header.name() + " is a " + header.kind() + ":";
            return new Translations.Outcome(Translations.Result.refused(
                what + " only a model can be translated to Modelica."), diagnostics);
        }
        String modelName = ((Model) root).getName();
        Path folder = outputFolder == null ? null : Packages.path(outputFolder);
        Translations.Placement placement = Translations.place(folder, within, modelName, rootName(uri));
        if (placement.refusal != null) {
            return new Translations.Outcome(Translations.Result.refused(placement.refusal), diagnostics);
        }

        TranslationResult translation;
        try {
            // As OMCv2.translateModel, but without recording the errors on the
            // resources the dropped objects come from (TRANSLATION diagnostics):
            // they are reported with the translation, and would stay with the
            // libraries, which are not reloaded.
            TransformationContext translated = new Transformer().transform((Model) root);
            translation = new TranslationResult(translated.target(), translated.trace(), translated.diagnostics());
        } catch (RuntimeException | StackOverflowError e) {
            return new Translations.Outcome(Translations.Result.refused("The translation failed: " + e
                + ". This is likely a CRML compiler bug."), diagnostics);
        }
        Translations.Result result = new Translations.Result();
        result.translated = true;
        result.modelName = modelName;
        result.within = placement.within;
        result.modelica = Translations.modelicaFile(placement.within, translation.text());
        result.runtimeLibrary = placement.runtimeLibrary(Translations.runtimeLibrary());
        result.runtimeLibraryFolder = placement.runtimeLibraryFolder == null ? null
            : Packages.uri(placement.runtimeLibraryFolder);
        result.notes.addAll(placement.notes);
        for (org.openmodelica.crml.compiler.crmlcv2.Diagnostic problem : translation.diagnostics()) {
            boolean error = problem.severity() == org.openmodelica.crml.compiler.crmlcv2.Diagnostic.Severity.ERROR;
            boolean warning = problem.severity() == org.openmodelica.crml.compiler.crmlcv2.Diagnostic.Severity.WARNING;
            if (!Translations.inDocument(problem, resource)) {
                if (error) result.errorsElsewhere++;
            } else if (error) {
                result.errors++;
            } else if (warning) {
                result.warnings++;
            }
        }
        diagnostics.addAll(Translations.diagnostics(translation.diagnostics(), resource, document));
        return new Translations.Outcome(result, diagnostics);
    }

    /**
     * The externals file of the document, if it is a model or library without
     * errors, as the compiler's command line writes it with
     * {@code --externals-json}.
     *
     * @return what to write, or why not, and the diagnostics of the document
     */
    public Externals.Outcome externals(String uri, ParsedDocument document) {
        if (isLibrary(uri)) {
            return new Externals.Outcome(Externals.Result.refused(
                "This is a library bundled with the language server: it has no externals to bind."), new ArrayList<>());
        }
        Checked checked = check(uri, document, "file");
        if (checked.refusal != null) {
            return new Externals.Outcome(Externals.Result.refused(checked.refusal), checked.diagnostics);
        }
        EObject root = checked.resource.getRoot();
        if (!(root instanceof Library)) {
            return new Externals.Outcome(Externals.Result.refused(
                "The file declares no model or library."), checked.diagnostics);
        }
        String file = URI.decode(URI.createURI(uri).lastSegment());
        return new Externals.Outcome(Externals.of((Library) root, file), checked.diagnostics);
    }

    /** A document checked as the compiler's command line checks it before it writes anything. */
    private static final class Checked {
        final CrmlResource resource;
        final List<Diagnostic> diagnostics;
        /** Why nothing is written: it has errors; null if it has none. */
        final String refusal;

        Checked(CrmlResource resource, List<Diagnostic> diagnostics, String refusal) {
            this.resource = resource;
            this.diagnostics = diagnostics;
            this.refusal = refusal;
        }
    }

    /**
     * Loads, resolves and validates the document; refuses it if it has syntax
     * errors, or errors in its object model.
     *
     * @param what what the document is called in the refusal: "The model has errors"
     */
    private Checked check(String uri, ParsedDocument document, String what) {
        CrmlResource resource = load(uri, document);
        if (!document.errors.isEmpty()) {
            return new Checked(resource, Diagnostics.syntax(document), "The file has syntax errors; fix them first.");
        }
        workspace.resolve(resource.getURI());
        EObject root = resource.getRoot();
        if (root != null) lastScopes.put(uri, ScopeSnapshot.at(root));
        workspace.validate(resource);
        List<Diagnostic> diagnostics = Diagnostics.of(resource, document);
        boolean errors = diagnostics.stream().anyMatch(d -> d.getSeverity() == DiagnosticSeverity.Error);
        return new Checked(resource, diagnostics, errors ? "The " + what + " has errors; fix them first." : null);
    }

    /**
     * The models and libraries the document of {@code resource} can depend
     * on: those of the workspace (the bundled libraries and the open
     * documents), but itself and those it already depends on; for a library,
     * only libraries.
     */
    private List<CompletionEngine.Root> dependable(CrmlResource resource) {
        RootHeader own = resource.getHeader();
        Set<String> excluded = new HashSet<>();
        if (own != null) {
            excluded.add(own.name());
            for (RootHeader.DependencyName dependency : own.dependencies()) excluded.add(dependency.name());
        }
        boolean library = own != null && !own.isModel();
        List<CompletionEngine.Root> roots = new ArrayList<>();
        for (String name : workspace.getIndex().names()) {
            if (name == null || excluded.contains(name)) continue;
            List<CrmlResource> declaring = workspace.getIndex().lookup(name).resources();
            if (declaring.isEmpty() || declaring.contains(resource)) continue;
            RootHeader header = declaring.get(0).getHeader();
            if (library && header.isModel()) continue;
            EObject root = declaring.get(0).getRoot();
            SourceMap map = declaring.get(0).getSourceMap();
            String documentation = root == null || map == null ? null : map.documentation(root);
            roots.add(new CompletionEngine.Root(name, header.kind(), documentation));
        }
        return roots;
    }

    private ScopeSnapshot scopeAt(String uri, CrmlResource resource, ParsedDocument document, Position position) {
        EObject root = resource.getRoot();
        if (root == null) return lastScopes.getOrDefault(uri, ScopeSnapshot.EMPTY);
        lastScopes.put(uri, ScopeSnapshot.at(root));
        // The innermost object at the last character before the cursor that
        // is not blank: what is being written, even if the parser gave up in
        // it before the cursor (Boolean b is |). Else at the cursor; else the root.
        SourceMap map = resource.getSourceMap();
        int offset = document.positions.offset(position);
        int before = offset;
        while (before > 0 && Character.isWhitespace(document.text.charAt(before - 1))) before--;
        EObject at = before > 0 ? map.objectAt(document.positions.codePointIndex(before - 1)) : null;
        if (at == null) at = map.objectAt(document.positions.codePointIndex(offset));
        return ScopeSnapshot.at(at == null ? root : at);
    }

    /** The object model of an analysed document, or null; for tests. */
    public EObject root(String uri) {
        CrmlResource resource = resource(uri);
        return resource == null ? null : resource.getRoot();
    }

    /**
     * Forgets a closed document: other documents can no longer depend on it,
     * unless it is a file of the package, which goes back to its text on disk.
     */
    public void close(String uri) {
        if (isLibrary(uri)) return;
        lastScopes.remove(uri);
        Path file = Packages.path(uri);
        if (inGroup(file) && Files.isRegularFile(file)) {
            fileChanged(file);
            return;
        }
        if (file != null && uri.equals(uris.get(file))) uris.remove(file);
        workspace.remove(URI.createURI(uri));
    }

    private CrmlResource resource(String uri) {
        URI key = URI.createURI(uri);
        for (CrmlResource resource : workspace.resources()) {
            if (key.equals(resource.getURI())) return resource;
        }
        return null;
    }

    private static String read(String name) {
        try (InputStream in = Analyzer.class.getResourceAsStream(LIBRARY_FOLDER + name)) {
            if (in == null) throw new IllegalStateException("The bundled library " + name + " is missing");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
