package org.openmodelica.crml.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.stream.Collectors;

import org.eclipse.lsp4j.ClientCapabilities;
import org.eclipse.lsp4j.DidChangeWatchedFilesCapabilities;
import org.eclipse.lsp4j.DidChangeWatchedFilesRegistrationOptions;
import org.eclipse.lsp4j.FileSystemWatcher;
import org.eclipse.lsp4j.InitializeParams;
import org.eclipse.lsp4j.InitializedParams;
import org.eclipse.lsp4j.Registration;
import org.eclipse.lsp4j.WorkspaceClientCapabilities;
import org.junit.jupiter.api.Test;
import org.openmodelica.crml.lsp.CrmlLanguageServer;
import org.openmodelica.crml.lsp.TestClient;

/** The server asks the client to watch package.mo and CRML files, for the package groups. */
class FileWatchingTest {
    @Test
    void asksTheClientToWatchPackagesAndCrmlFiles() {
        TestClient client = new TestClient();
        CrmlLanguageServer server = new CrmlLanguageServer();
        server.connect(client);
        InitializeParams params = new InitializeParams();
        ClientCapabilities capabilities = new ClientCapabilities();
        WorkspaceClientCapabilities workspace = new WorkspaceClientCapabilities();
        workspace.setDidChangeWatchedFiles(new DidChangeWatchedFilesCapabilities(true));
        capabilities.setWorkspace(workspace);
        params.setCapabilities(capabilities);
        server.initialize(params).join();
        server.initialized(new InitializedParams());

        assertEquals(1, client.registrations.size());
        Registration registration = client.registrations.get(0).getRegistrations().get(0);
        assertEquals("workspace/didChangeWatchedFiles", registration.getMethod());
        List<String> globs = ((DidChangeWatchedFilesRegistrationOptions) registration.getRegisterOptions()).getWatchers()
            .stream().map(FileSystemWatcher::getGlobPattern).map(p -> p.getLeft()).collect(Collectors.toList());
        assertEquals(List.of("**/package.mo", "**/*.crml"), globs);
    }

    @Test
    void doesNotAskAClientThatCannotWatch() {
        TestClient client = new TestClient();
        CrmlLanguageServer server = new CrmlLanguageServer();
        server.connect(client);
        server.initialize(new InitializeParams()).join();
        server.initialized(new InitializedParams());
        assertEquals(List.of(), client.registrations);
    }
}
