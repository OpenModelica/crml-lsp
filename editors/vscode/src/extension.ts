import * as vscode from "vscode";
import { LanguageClient } from "vscode-languageclient/node";
import { lexicalTokens, TOKEN_TYPES } from "./lexical.js";
import { LIBRARY_SCHEME, LIBRARY_TEXT_REQUEST, LibraryTextParams, missingLibraryText } from "./libraries.js";
import { startLanguageServer } from "./server.js";
import { registerExternalsExport, registerTranslation } from "./translate.js";
import { trackUntranslatableFiles } from "./untranslatable.js";

const legend = new vscode.SemanticTokensLegend([...TOKEN_TYPES], []);

/**
 * Highlights CRML from the ANTLR lexer, in-process, so colour appears
 * immediately and does not depend on the language server.
 */
class LexicalSemanticTokensProvider implements vscode.DocumentSemanticTokensProvider {
    provideDocumentSemanticTokens(document: vscode.TextDocument): vscode.SemanticTokens {
        const builder = new vscode.SemanticTokensBuilder(legend);
        for (const token of lexicalTokens(document.getText())) {
            builder.push(token.line, token.character, token.length, TOKEN_TYPES.indexOf(token.type));
        }
        return builder.build();
    }
}

/**
 * The text of the libraries bundled with the server, for definitions in them:
 * read-only documents, which the client then also sends to the server. Asked
 * for when such a document opens, possibly while the server is still starting,
 * e.g. for an editor restored with the window.
 */
class LibraryContentProvider implements vscode.TextDocumentContentProvider {
    constructor(private readonly started: () => Promise<LanguageClient | undefined>) {
    }

    async provideTextDocumentContent(uri: vscode.Uri): Promise<string> {
        const server = await this.started();
        if (!server) return missingLibraryText(uri.toString(), "the CRML language server is not running.");
        const params: LibraryTextParams = { uri: uri.toString() };
        const text = await server.sendRequest<string | null>(LIBRARY_TEXT_REQUEST, params);
        return text ?? missingLibraryText(uri.toString(), "the CRML language server has no such library.");
    }
}

let client: LanguageClient | undefined;

export function activate(context: vscode.ExtensionContext): void {
    context.subscriptions.push(vscode.languages.registerDocumentSemanticTokensProvider(
        { language: "crml" }, new LexicalSemanticTokensProvider(), legend));

    const output = vscode.window.createOutputChannel("CRML Language Server", { log: true });
    context.subscriptions.push(output);

    const start = async () => {
        try {
            client = await startLanguageServer(context, output);
        } catch (error) {
            output.error(`The language server failed to start: ${(error as Error).message}`);
            output.show(true);
        }
    };
    let starting: Promise<void> = Promise.resolve();
    context.subscriptions.push(vscode.workspace.registerTextDocumentContentProvider(LIBRARY_SCHEME,
        new LibraryContentProvider(async () => {
            await starting;
            return client;
        })));
    registerTranslation(context, () => client, output);
    trackUntranslatableFiles(context);
    registerExternalsExport(context, () => client, output);
    context.subscriptions.push(vscode.commands.registerCommand("crml.restartLanguageServer", async () => {
        await client?.stop();
        client = undefined;
        starting = start();
        await starting;
    }));

    // Not awaited: highlighting is already registered and must not wait for the JVM.
    starting = start();
}

export function deactivate(): Thenable<void> | undefined {
    return client?.stop();
}
