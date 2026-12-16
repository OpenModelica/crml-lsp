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
 * The context key that lists the CRML files that cannot be translated, by
 * URI: the menus of the translation leave them out with
 * `resource not in crml.untranslatableFiles`.
 */
export const UNTRANSLATABLE_FILES = "crml.untranslatableFiles";
