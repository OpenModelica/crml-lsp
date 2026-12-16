package org.openmodelica.crml.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.openmodelica.crml.lsp.packages.PackagesTest.write;

import java.nio.file.Path;
import java.util.List;

import org.eclipse.lsp4j.DidChangeWorkspaceFoldersParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializeResult;
import org.eclipse.lsp4j.TextDocumentItem;
import org.eclipse.lsp4j.WorkspaceFolder;
import org.eclipse.lsp4j.WorkspaceFoldersChangeEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openmodelica.crml.lsp.packages.Packages;

/** The CRML files in no package of the workspace folders are seen by the documents in no package. */
class WorkspaceFoldersTest {
    private static final String LIBRARY = "library L is {\n  Operator [Boolean] 'twice' Boolean b = b and b;\n};";
    private static final String MODEL = "model M is L union {\n  Boolean a is external;\n  Boolean b is 'twice' a;\n};";

    @TempDir
    Path tmp;

    @Test
    void readsTheLooseFilesOfTheWorkspaceFoldersTheClientOpensWith() throws Exception {
        write(tmp.resolve("libraries").resolve("L.crml"), LIBRARY);
        TestClient client = new TestClient();
        CrmlLanguageServer server = new CrmlLanguageServer();
        server.connect(client);
        InitializeParams params = new InitializeParams();
        params.setWorkspaceFolders(List.of(new WorkspaceFolder(Packages.uri(tmp), "work")));
        InitializeResult result = server.initialize(params).join();
        assertTrue(result.getCapabilities().getWorkspace().getWorkspaceFolders().getSupported());
        assertTrue(result.getCapabilities().getWorkspace().getWorkspaceFolders().getChangeNotifications().getRight());

        String uri = Packages.uri(tmp.resolve("M.crml"));
        server.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(uri, "crml", 1, MODEL)));
        assertEquals(List.of(), client.awaitDiagnostics(uri, 1).getDiagnostics());
    }

    @Test
    void readsThoseOfTheRootOfAnOlderClient() {
        InitializeParams params = new InitializeParams();
        params.setRootUri("file:///work/");
        assertEquals(List.of("file:///work/"), CrmlLanguageServer.workspaceFolders(params));
        assertEquals(List.of(), CrmlLanguageServer.workspaceFolders(new InitializeParams()), "a single file");
    }

    @Test
    void followsTheWorkspaceFoldersAddedAndRemoved() throws Exception {
        Path other = tmp.resolve("other");
        write(other.resolve("L.crml"), LIBRARY);
        Path work = tmp.resolve("work");
        TestClient client = new TestClient();
        CrmlLanguageServer server = new CrmlLanguageServer();
        server.connect(client);
        InitializeParams params = new InitializeParams();
        params.setWorkspaceFolders(List.of(new WorkspaceFolder(Packages.uri(work), "work")));
        server.initialize(params).join();

        String uri = Packages.uri(work.resolve("M.crml"));
        server.getTextDocumentService().didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(uri, "crml", 1, MODEL)));
        assertEquals(1, client.awaitDiagnostics(uri, 1).getDiagnostics().size(), "L is missing");

        WorkspaceFolder added = new WorkspaceFolder(Packages.uri(other), "other");
        server.getWorkspaceService().didChangeWorkspaceFolders(new DidChangeWorkspaceFoldersParams(
            new WorkspaceFoldersChangeEvent(List.of(added), List.of())));
        assertEquals(List.of(), client.awaitDiagnostics(uri, 2).getDiagnostics());

        server.getWorkspaceService().didChangeWorkspaceFolders(new DidChangeWorkspaceFoldersParams(
            new WorkspaceFoldersChangeEvent(List.of(), List.of(added))));
        assertEquals(1, client.awaitDiagnostics(uri, 3).getDiagnostics().size(), "L is missing again");
    }
}
