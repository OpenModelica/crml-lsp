package org.openmodelica.crml.lsp;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.lsp4j.DidChangeConfigurationParams;
import org.eclipse.lsp4j.DidChangeWatchedFilesParams;
import org.eclipse.lsp4j.DidChangeWorkspaceFoldersParams;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.services.WorkspaceService;
import org.openmodelica.crml.lsp.packages.Packages;

/**
 * Workspace notifications: files changed on disk, which the server watches
 * for its groups (a package.mo, a CRML file), and workspace folders added or
 * removed, whose loose CRML files the default group reads; see
 * {@link org.openmodelica.crml.lsp.analysis.Groups}.
 */
public class CrmlWorkspaceService implements WorkspaceService {
    private final CrmlTextDocumentService documents;

    /** The URIs of the workspace folders. */
    private final Set<String> folders = new LinkedHashSet<>();

    CrmlWorkspaceService(CrmlTextDocumentService documents) {
        this.documents = documents;
    }

    /** The workspace folders the client opened with, by URI. */
    synchronized void folders(List<String> uris) {
        folders.clear();
        folders.addAll(uris);
        documents.workspaceFolders(paths());
    }

    @Override
    public synchronized void didChangeWorkspaceFolders(DidChangeWorkspaceFoldersParams params) {
        if (params == null || params.getEvent() == null) return;
        if (params.getEvent().getRemoved() != null) {
            for (WorkspaceFolder folder : params.getEvent().getRemoved()) folders.remove(folder.getUri());
        }
        if (params.getEvent().getAdded() != null) {
            for (WorkspaceFolder folder : params.getEvent().getAdded()) folders.add(folder.getUri());
        }
        documents.workspaceFolders(paths());
    }

    /** The workspace folders on disk; others, e.g. remote ones, have no files the server can read. */
    private List<Path> paths() {
        List<Path> paths = new ArrayList<>();
        for (String uri : folders) {
            Path path = Packages.path(uri);
            if (path != null) paths.add(path);
        }
        return paths;
    }

    @Override
    public void didChangeConfiguration(DidChangeConfigurationParams params) {
    }

    @Override
    public void didChangeWatchedFiles(DidChangeWatchedFilesParams params) {
        if (params != null && params.getChanges() != null && !params.getChanges().isEmpty()) {
            documents.filesChanged(params.getChanges());
        }
    }
}
