// The libraries bundled with the language server, as the editor shows them
// when a definition is in one of them: read-only documents whose text the
// server sends. Without the VS Code API so it can be tested under plain Node.

/** The URI scheme of the bundled libraries, as the server names them: crml-library:/ETL.crml. */
export const LIBRARY_SCHEME = "crml-library";

/** The request of the language server for the text of a bundled library; see CrmlLanguageServer.java. */
export const LIBRARY_TEXT_REQUEST = "crml/libraryText";

export interface LibraryTextParams {
    uri: string;
}

/** What a document of a bundled library shows if the server has no such library, or is not running. */
export function missingLibraryText(uri: string, reason: string): string {
    return `// ${uri}: ${reason}\n`;
}
