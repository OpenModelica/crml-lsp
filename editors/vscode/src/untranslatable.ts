import * as vscode from "vscode";
import { definitionKind, untranslatable, UNTRANSLATABLE_FILES } from "./definitionKind.js";

const decoder = new TextDecoder("utf-8");
/** How long the list waits for more changes before it is given to VS Code, in milliseconds. */
const DELAY = 200;

/**
 * Keeps the context key {@link UNTRANSLATABLE_FILES} up to date: the CRML
 * libraries and packages, which "Translate to Modelica" is not offered for
 * in the menus. Open documents count as edited; other files of the
 * workspace as they are on disk, followed by a file watcher.
 */
export function trackUntranslatableFiles(context: vscode.ExtensionContext): void {
    const files = new Set<string>();
    let timer: ReturnType<typeof setTimeout> | undefined;
    const publish = () => {
        if (timer) clearTimeout(timer);
        timer = setTimeout(() => {
            timer = undefined;
            void vscode.commands.executeCommand("setContext", UNTRANSLATABLE_FILES, [...files]);
        }, DELAY);
    };
    context.subscriptions.push({ dispose: () => timer && clearTimeout(timer) });

    const take = (uri: vscode.Uri, text: string | undefined) => {
        const key = uri.toString();
        const was = files.has(key);
        const is = text !== undefined && untranslatable(definitionKind(text));
        if (is) files.add(key); else files.delete(key);
        if (was !== is) publish();
    };
    const isCrml = (uri: vscode.Uri) => uri.path.toLowerCase().endsWith(".crml");
    const isOpen = (uri: vscode.Uri) => vscode.workspace.textDocuments.some(d => d.uri.toString() === uri.toString());
    const read = async (uri: vscode.Uri) => {
        if (!isCrml(uri) || isOpen(uri)) return;
        try {
            take(uri, decoder.decode(await vscode.workspace.fs.readFile(uri)));
        } catch {
            take(uri, undefined);
        }
    };
    const document = (d: vscode.TextDocument) => {
        if (d.languageId === "crml") take(d.uri, d.getText());
    };

    for (const d of vscode.workspace.textDocuments) document(d);
    context.subscriptions.push(
        vscode.workspace.onDidOpenTextDocument(document),
        vscode.workspace.onDidChangeTextDocument(event => document(event.document)),
        // Unsaved changes are gone with the editor: the file counts as on disk again.
        vscode.workspace.onDidCloseTextDocument(d => {
            if (d.uri.scheme === "file") void read(d.uri); else take(d.uri, undefined);
        }));

    const watcher = vscode.workspace.createFileSystemWatcher("**/*.crml");
    context.subscriptions.push(watcher,
        watcher.onDidCreate(read),
        watcher.onDidChange(read),
        watcher.onDidDelete(uri => take(uri, undefined)));
    void vscode.workspace.findFiles("**/*.crml", "**/node_modules/**").then(uris => Promise.all(uris.map(read)));
}
