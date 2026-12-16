package org.openmodelica.crml.lsp;

import org.eclipse.lsp4j.DidChangeConfigurationParams;
import org.eclipse.lsp4j.DidChangeWatchedFilesParams;
import org.eclipse.lsp4j.services.WorkspaceService;

/**
 * Workspace notifications: files changed on disk, which the server watches
 * for its package groups (a package.mo, a CRML file); see {@link org.openmodelica.crml.lsp.analysis.Groups}.
 */
public class CrmlWorkspaceService implements WorkspaceService {
    private final CrmlTextDocumentService documents;

    CrmlWorkspaceService(CrmlTextDocumentService documents) {
        this.documents = documents;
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
