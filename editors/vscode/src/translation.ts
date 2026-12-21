// The translation of CRML models to Modelica, without the VS Code API so it
// can be tested under plain Node: the protocol of the server's request, the
// names of the files written, and what the user is told.

/** The command that translates: in the editor title, the menus and the code lens of the server. */
export const TRANSLATE_COMMAND = "crml.translateToModelica";

/** The request of the language server; see Translations.java. */
export const TRANSLATE_REQUEST = "crml/translate";

/** The Modelica library the generated code uses, written next to it. */
export const RUNTIME_LIBRARY = "CRMLtoModelica.mo";

export interface TranslateParams {
    uri: string;
    /** The text to translate, unsaved changes included. */
    text: string;
    /** The package the generated class is placed in outside packages (crml.translation.within); empty for the top level. */
    within: string;
    /** The folder the Modelica file is written to. If it holds a package.mo, the class goes into that package. */
    outputFolder: string;
}

export interface TranslateResult {
    /** True if there is Modelica to write; else message says why not. */
    translated: boolean;
    message?: string;
    modelName?: string;
    /** The Modelica text, starting with its within clause. */
    modelica?: string;
    /** The package of that within clause; empty for the top level. */
    within?: string;
    /** CRMLtoModelica.mo, as the compiler that translated it has it, with a within clause inside a package. */
    runtimeLibrary?: string;
    /** Where to write runtimeLibrary: the root package of the output folder; absent for the output folder itself. */
    runtimeLibraryFolder?: string;
    /** Where the files go that the user should know, e.g. that the package of the output folder overrides crml.translation.within. */
    notes?: string[];
    /** Elements of the model dropped or translated wrongly, and translated otherwise than asked. */
    errors: number;
    warnings: number;
    /** Elements of other files, such as unused operators of a library, that could not be translated. */
    errorsElsewhere: number;
}

/** `a/b/Name.crml` to `Name.mo`, as the compiler's command line names it. */
export function modelicaFileName(crmlPath: string): string {
    const name = crmlPath.slice(crmlPath.lastIndexOf("/") + 1);
    return (name.toLowerCase().endsWith(".crml") ? name.slice(0, -".crml".length) : name) + ".mo";
}

/**
 * The folder the Modelica files go to, as the crml.translation.outputFolder
 * setting says: next to the CRML file if it is empty, the folder itself if
 * it is absolute, else relative to the workspace folder of the CRML file, or
 * to the CRML file's folder outside a workspace.
 */
export type OutputFolder =
    | { kind: "besideSource" }
    | { kind: "absolute", path: string }
    | { kind: "relative", path: string };

export function outputFolder(setting: string | undefined): OutputFolder {
    const path = (setting ?? "").trim();
    if (path === "") return { kind: "besideSource" };
    if (path.startsWith("/") || path.startsWith("\\") || /^[A-Za-z]:[\\/]/.test(path)) return { kind: "absolute", path };
    return { kind: "relative", path };
}

/** True if CRMLtoModelica.mo has to be written: it is missing, or not the one the compiler generated for. */
export function needsRuntimeLibrary(existing: string | undefined, wanted: string): boolean {
    return existing === undefined || existing.replace(/\r\n/g, "\n") !== wanted.replace(/\r\n/g, "\n");
}

/**
 * What to tell about a translation that was written: a warning if elements
 * of the model were lost, or if there are notes on where the files went;
 * else a short note for the status bar.
 */
export function outcomeMessage(fileName: string, result: TranslateResult): { warning: boolean, text: string } {
    const placement = (result.notes ?? []).join(" ");
    if (result.errors > 0) {
        const elements = result.errors === 1 ? "1 element" : `${result.errors} elements`;
        return { warning: true, text: `${fileName} written, but ${elements} of ${result.modelName} could not be translated; see Problems.`
            + (placement ? ` ${placement}` : "") };
    }
    if (placement) return { warning: true, text: `${fileName} written. ${placement}` };
    const notes: string[] = [];
    if (result.warnings > 0) notes.push(result.warnings === 1 ? "1 warning" : `${result.warnings} warnings`);
    if (result.errorsElsewhere > 0) {
        notes.push(`${result.errorsElsewhere} library ${result.errorsElsewhere === 1 ? "element" : "elements"} not translated`);
    }
    return { warning: false, text: `${fileName} written` + (notes.length ? ` (${notes.join(", ")})` : "") };
}

// ── Externals ────────────────────────────────────────────────

/** The command that exports the externals file of a model or library, for OMEdit's bindings editor. */
export const EXPORT_EXTERNALS_COMMAND = "crml.exportExternals";

/** The request of the language server; see Externals.java. */
export const EXTERNALS_REQUEST = "crml/externals";

export interface ExternalsParams {
    uri: string;
    /** The text to export the externals of, unsaved changes included. */
    text: string;
}

export interface ExternalsResult {
    /** True if there is a file to write; else message says why not. */
    exported: boolean;
    message?: string;
    /** The name of the model or library. */
    name?: string;
    /** The text of the externals file. */
    json?: string;
    classes: number;
    externals: number;
    sets: number;
    instances: number;
    requirements: number;
}

/** `a/b/Name.crml` to `Name_externals.json`, as the compiler's command line names it, next to `Name.mo`. */
export function externalsFileName(crmlPath: string): string {
    return modelicaFileName(crmlPath).slice(0, -".mo".length) + "_externals.json";
}

/** What to tell about an externals file that was written: what it lists. */
export function externalsMessage(fileName: string, result: ExternalsResult): string {
    const counts: [number, string, string][] = [
        [result.classes, "class", "classes"],
        [result.externals, "external", "externals"],
        [result.sets, "external set", "external sets"],
        [result.instances, "instance", "instances"],
        [result.requirements, "requirement", "requirements"],
    ];
    const listed = counts.filter(([n]) => n > 0).map(([n, one, many]) => `${n} ${n === 1 ? one : many}`);
    return `${fileName} written` + (listed.length ? `: ${listed.join(", ")}` : ", with nothing to bind");
}
