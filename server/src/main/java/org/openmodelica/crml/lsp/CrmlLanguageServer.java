package org.openmodelica.crml.lsp;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.eclipse.lsp4j.CodeLensOptions;
import org.eclipse.lsp4j.CompletionItemCapabilities;
import org.eclipse.lsp4j.CompletionOptions;
import org.eclipse.lsp4j.DidChangeWatchedFilesRegistrationOptions;
import org.eclipse.lsp4j.FileSystemWatcher;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.InitializedParams;
import org.eclipse.lsp4j.MarkupKind;
import org.eclipse.lsp4j.Registration;
import org.eclipse.lsp4j.RegistrationParams;
import org.eclipse.lsp4j.SemanticTokensWithRegistrationOptions;
import org.eclipse.lsp4j.ServerCapabilities;
import org.eclipse.lsp4j.ServerInfo;
import org.eclipse.lsp4j.TextDocumentSyncKind;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.WorkspaceFoldersOptions;
import org.eclipse.lsp4j.WorkspaceServerCapabilities;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest;
import org.eclipse.lsp4j.services.LanguageClient;
import org.eclipse.lsp4j.services.LanguageClientAware;
import org.eclipse.lsp4j.services.LanguageServer;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.eclipse.lsp4j.services.WorkspaceService;
import org.openmodelica.crml.lsp.analysis.Analyzer;
import org.openmodelica.crml.lsp.features.completion.CompletionEngine;
import org.openmodelica.crml.lsp.features.externals.Externals;
import org.openmodelica.crml.lsp.features.semantictokens.SemanticTokensProvider;
import org.openmodelica.crml.lsp.features.translation.Translations;
import org.openmodelica.crml.lsp.packages.Packages;

/** The CRML language server: protocol lifecycle and the services it offers. */
public class CrmlLanguageServer implements LanguageServer, LanguageClientAware {
    public static final String NAME = "CRML Language Server";
    /**
     * Initialization option set by clients that highlight CRML themselves,
     * like the VS Code extension. The server then offers no semantic tokens,
     * which would only repeat the client's.
     */
    public static final String CLIENT_HIGHLIGHTING = "clientHighlighting";

    /** The id of the registration of the file watchers. */
    static final String WATCHERS = "crml-watched-files";
    /** What the server watches: package.mo files for the package groups, CRML files for their contents. */
    static final List<String> WATCHED = List.of("**/" + Packages.PACKAGE_FILE, "**/*" + Packages.CRML_EXTENSION);

    private final CrmlTextDocumentService documents = new CrmlTextDocumentService();
    private final CrmlWorkspaceService workspace = new CrmlWorkspaceService(documents);
    private volatile LanguageClient client;
    /** True if the client registers file watchers when the server asks it to. */
    private volatile boolean watchFiles;
    private boolean shutdownRequested;

    @Override
    public void connect(LanguageClient client) {
        this.client = client;
        documents.connect(client);
    }

    @Override
    public CompletableFuture<InitializeResult> initialize(InitializeParams params) {
        ServerCapabilities capabilities = new ServerCapabilities();
        // Each change sends the whole document; analysis re-reads it anyway.
        capabilities.setTextDocumentSync(TextDocumentSyncKind.Full);
        capabilities.setDocumentSymbolProvider(true);
        // Asked for explicitly (Ctrl+Space), and by typing the dot of a path or what a type follows in a header.
        capabilities.setCompletionProvider(new CompletionOptions(true, CompletionEngine.TRIGGER_CHARACTERS));
        capabilities.setHoverProvider(true);
        capabilities.setDefinitionProvider(true);
        capabilities.setCodeLensProvider(new CodeLensOptions(false));
        WorkspaceFoldersOptions folders = new WorkspaceFoldersOptions();
        folders.setSupported(true);
        folders.setChangeNotifications(true);
        capabilities.setWorkspace(new WorkspaceServerCapabilities(folders));
        workspace.folders(workspaceFolders(params));
        documents.support(clientSupport(params));
        documents.hoverMarkdown(hoverMarkdown(params));
        documents.definitionLinks(definitionLinks(params));
        watchFiles = params.getCapabilities() != null && params.getCapabilities().getWorkspace() != null
            && params.getCapabilities().getWorkspace().getDidChangeWatchedFiles() != null
            && Boolean.TRUE.equals(params.getCapabilities().getWorkspace().getDidChangeWatchedFiles().getDynamicRegistration());
        if (!option(params, CLIENT_HIGHLIGHTING)) {
            SemanticTokensWithRegistrationOptions tokens = new SemanticTokensWithRegistrationOptions(SemanticTokensProvider.LEGEND);
            tokens.setFull(true);
            capabilities.setSemanticTokensProvider(tokens);
        }

        String version = CrmlLanguageServer.class.getPackage().getImplementationVersion();
        return CompletableFuture.completedFuture(
            new InitializeResult(capabilities, new ServerInfo(NAME, version)));
    }

    /**
     * Asks the client to report changes of package.mo and CRML files on disk,
     * if it can: package groups follow them. Without, a group sees the files
     * as they were when it was made.
     */
    @Override
    public void initialized(InitializedParams params) {
        LanguageClient client = this.client;
        if (!watchFiles || client == null) return;
        List<FileSystemWatcher> watchers = new java.util.ArrayList<>();
        for (String glob : WATCHED) watchers.add(new FileSystemWatcher(Either.forLeft(glob)));
        Registration registration = new Registration(WATCHERS, "workspace/didChangeWatchedFiles",
            new DidChangeWatchedFilesRegistrationOptions(watchers));
        client.registerCapability(new RegistrationParams(List.of(registration))).exceptionally(error -> {
            System.err.println("The client did not watch the files: " + error);
            return null;
        });
    }

    /**
     * The URIs of the workspace folders: those the client names, or its root
     * if it names none, as older clients do; none for a single file.
     */
    @SuppressWarnings("deprecation")
    static List<String> workspaceFolders(InitializeParams params) {
        List<String> uris = new java.util.ArrayList<>();
        if (params.getWorkspaceFolders() != null) {
            for (WorkspaceFolder folder : params.getWorkspaceFolders()) {
                if (folder != null && folder.getUri() != null) uris.add(folder.getUri());
            }
        }
        if (uris.isEmpty() && params.getRootUri() != null) uris.add(params.getRootUri());
        if (uris.isEmpty() && params.getRootPath() != null) {
            try {
                uris.add(java.nio.file.Paths.get(params.getRootPath()).toUri().toString());
            } catch (RuntimeException e) {
                System.err.println("Cannot read the root path " + params.getRootPath() + ": " + e);
            }
        }
        return uris;
    }

    /** What the client's completion can show, from its capabilities. */
    private static CompletionEngine.ClientSupport clientSupport(InitializeParams params) {
        CompletionItemCapabilities item = null;
        if (params.getCapabilities() != null && params.getCapabilities().getTextDocument() != null
            && params.getCapabilities().getTextDocument().getCompletion() != null) {
            item = params.getCapabilities().getTextDocument().getCompletion().getCompletionItem();
        }
        if (item == null) return new CompletionEngine.ClientSupport(false, false, false);
        return new CompletionEngine.ClientSupport(
            Boolean.TRUE.equals(item.getSnippetSupport()),
            Boolean.TRUE.equals(item.getLabelDetailsSupport()),
            item.getDocumentationFormat() != null && item.getDocumentationFormat().contains(MarkupKind.MARKDOWN));
    }

    /** True if the client shows Markdown in hovers, or does not say. */
    private static boolean hoverMarkdown(InitializeParams params) {
        if (params.getCapabilities() == null || params.getCapabilities().getTextDocument() == null
            || params.getCapabilities().getTextDocument().getHover() == null
            || params.getCapabilities().getTextDocument().getHover().getContentFormat() == null) {
            return true;
        }
        return params.getCapabilities().getTextDocument().getHover().getContentFormat().contains(MarkupKind.MARKDOWN);
    }

    /** True if the client takes links for definitions (LSP 3.14), false if it does not say. */
    private static boolean definitionLinks(InitializeParams params) {
        return params.getCapabilities() != null && params.getCapabilities().getTextDocument() != null
            && params.getCapabilities().getTextDocument().getDefinition() != null
            && Boolean.TRUE.equals(params.getCapabilities().getTextDocument().getDefinition().getLinkSupport());
    }

    private static boolean option(InitializeParams params, String name) {
        Object options = params.getInitializationOptions();
        if (!(options instanceof JsonObject)) return false;
        JsonElement value = ((JsonObject) options).get(name);
        return value != null && value.isJsonPrimitive() && value.getAsBoolean();
    }

    /**
     * {@code crml/translate}: translates a CRML model to Modelica. The client
     * writes the result; see {@link Translations}.
     */
    @JsonRequest(Translations.METHOD)
    public CompletableFuture<Translations.Result> translate(Translations.Params params) {
        return documents.translate(params);
    }

    /**
     * {@code crml/externals}: the externals file of a CRML model or library,
     * for OMEdit's bindings editor. The client writes it; see {@link Externals}.
     */
    @JsonRequest(Externals.METHOD)
    public CompletableFuture<Externals.Result> externals(Externals.Params params) {
        return documents.externals(params);
    }

    /** The method of {@link #libraryText}. */
    static final String LIBRARY_TEXT_METHOD = "crml/libraryText";

    /** The parameters of {@link #libraryText}. */
    public static final class LibraryTextParams {
        /** The URI of a bundled library, e.g. crml-library:/ETL.crml, as definitions name it. */
        public String uri;
    }

    /**
     * {@code crml/libraryText}: the text of a bundled library, so that the
     * client can show it, read-only, when a definition is in it; null if the
     * URI is not that of a bundled library.
     */
    @JsonRequest(LIBRARY_TEXT_METHOD)
    public CompletableFuture<String> libraryText(LibraryTextParams params) {
        return CompletableFuture.completedFuture(params == null ? null : Analyzer.libraryText(params.uri));
    }

    @Override
    public CompletableFuture<Object> shutdown() {
        shutdownRequested = true;
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public void exit() {
        // The protocol asks for exit code 1 when exit comes without shutdown.
        System.exit(shutdownRequested ? 0 : 1);
    }

    @Override
    public TextDocumentService getTextDocumentService() {
        return documents;
    }

    @Override
    public WorkspaceService getWorkspaceService() {
        return workspace;
    }
}
