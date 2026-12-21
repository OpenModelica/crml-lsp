// What a CRML file declares, from its first word: free of the VS Code API so
// it can be tested under plain Node.
import { CharStream, Token } from "antlr4ng";
import { crmlLexer } from "./generated/crmlLexer.js";

/** The kinds of definition a CRML file starts with: `model M is …`, `library L is …`, `package P is …`. */
export type DefinitionKind = "model" | "library" | "package";

const KINDS: ReadonlySet<string> = new Set<DefinitionKind>(["model", "library", "package"]);

/**
 * The kind of definition the text starts with, after comments and blanks;
 * undefined if it starts with anything else, or with nothing yet.
 */
export function definitionKind(text: string): DefinitionKind | undefined {
    const lexer = new crmlLexer(CharStream.fromString(text));
    lexer.removeErrorListeners();
    for (let token = lexer.nextToken(); token.type !== Token.EOF; token = lexer.nextToken()) {
        if (token.channel !== Token.DEFAULT_CHANNEL) continue;
        const word = token.text ?? "";
        return KINDS.has(word) ? word as DefinitionKind : undefined;
    }
    return undefined;
}

/**
 * True if only a model translates to Modelica, and the file is sure not to
 * be one: a library or a package. A file that does not say yet, e.g. a new
 * one, keeps the command.
 */
export function untranslatable(kind: DefinitionKind | undefined): boolean {
    return kind === "library" || kind === "package";
}

/**
 * The context key that lists the CRML files that cannot be translated, as
 * {@link contextValues} gives them: the menus of the translation leave them
 * out with {@link NOT_UNTRANSLATABLE}.
 */
export const UNTRANSLATABLE_FILES = "crml.untranslatableFiles";

/** The when clause of the translation's menus: neither the URI nor the path of the file is listed. */
export const NOT_UNTRANSLATABLE =
    `resource not in ${UNTRANSLATABLE_FILES} && resourcePath not in ${UNTRANSLATABLE_FILES}`;

/** A URI, as far as {@link contextValues} reads it: vscode.Uri has these. */
export interface UriLike {
    readonly scheme: string;
    readonly path: string;
    readonly fsPath: string;
    toString(): string;
}

/**
 * The values a menu's when clause can match a file by: its URI, as the
 * `resource` key holds it, and its path, as `resourcePath` holds it (the file
 * system path of a file, else the URI's path). The URI alone is not enough in
 * a remote window, e.g. WSL: the window names the file
 * vscode-remote://wsl+…/home/…, while the extension, which runs remotely,
 * names it file:///home/…, and context values are not translated between
 * them. The path is the same on both sides.
 */
export function contextValues(uri: UriLike): string[] {
    return [uri.toString(), uri.scheme === "file" ? uri.fsPath : uri.path];
}
