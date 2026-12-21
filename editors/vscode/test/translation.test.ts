import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { test } from "node:test";
import { NOT_UNTRANSLATABLE, UNTRANSLATABLE_FILES } from "../src/definitionKind.js";
import {
    EXPORT_EXTERNALS_COMMAND, externalsFileName, externalsMessage, ExternalsResult,
    modelicaFileName, needsRuntimeLibrary, outcomeMessage, outputFolder, TRANSLATE_COMMAND, TranslateResult,
} from "../src/translation.js";

const manifest = JSON.parse(readFileSync(join(__dirname, "..", "package.json"), "utf8"));

test("names the Modelica file after the CRML file, as the compiler's command line does", () => {
    assert.equal(modelicaFileName("/work/req/Speed.crml"), "Speed.mo");
    assert.equal(modelicaFileName("/work/req/Speed.CRML"), "Speed.mo");
    assert.equal(modelicaFileName("Speed"), "Speed.mo");
});

test("reads crml.translation.outputFolder", () => {
    assert.deepEqual(outputFolder(""), { kind: "besideSource" });
    assert.deepEqual(outputFolder(undefined), { kind: "besideSource" });
    assert.deepEqual(outputFolder("  "), { kind: "besideSource" });
    assert.deepEqual(outputFolder("generated/modelica"), { kind: "relative", path: "generated/modelica" });
    assert.deepEqual(outputFolder("/tmp/out"), { kind: "absolute", path: "/tmp/out" });
    assert.deepEqual(outputFolder("C:\\out"), { kind: "absolute", path: "C:\\out" });
    assert.deepEqual(outputFolder("c:/out"), { kind: "absolute", path: "c:/out" });
});

test("writes CRMLtoModelica.mo when it is missing or another version", () => {
    assert.equal(needsRuntimeLibrary(undefined, "package CRMLtoModelica\nend CRMLtoModelica;\n"), true);
    assert.equal(needsRuntimeLibrary("package CRMLtoModelica\nend CRMLtoModelica;\n", "package CRMLtoModelica\nend CRMLtoModelica;\n"), false);
    assert.equal(needsRuntimeLibrary("package CRMLtoModelica\r\nend CRMLtoModelica;\r\n", "package CRMLtoModelica\nend CRMLtoModelica;\n"), false,
        "line endings a checkout changed do not count");
    assert.equal(needsRuntimeLibrary("package CRMLtoModelica\n  // older\nend CRMLtoModelica;\n", "package CRMLtoModelica\nend CRMLtoModelica;\n"), true);
});

test("warns only when elements of the model itself were not translated", () => {
    const result: TranslateResult = { translated: true, modelName: "Speed", errors: 0, warnings: 0, errorsElsewhere: 0 };
    assert.deepEqual(outcomeMessage("Speed.mo", result), { warning: false, text: "Speed.mo written" });
    assert.deepEqual(outcomeMessage("Speed.mo", { ...result, errorsElsewhere: 4 }),
        { warning: false, text: "Speed.mo written (4 library elements not translated)" });
    assert.deepEqual(outcomeMessage("Speed.mo", { ...result, warnings: 1, errorsElsewhere: 1 }),
        { warning: false, text: "Speed.mo written (1 warning, 1 library element not translated)" });
    assert.deepEqual(outcomeMessage("Speed.mo", { ...result, errors: 2 }),
        { warning: true, text: "Speed.mo written, but 2 elements of Speed could not be translated; see Problems." });
});

test("warns with the notes on where the files went", () => {
    const result: TranslateResult = { translated: true, modelName: "Speed", errors: 0, warnings: 0, errorsElsewhere: 0 };
    const note = "crml.translation.within is Requirements, but Speed.mo is written into package Lib, so it is placed in Lib.";
    assert.deepEqual(outcomeMessage("Speed.mo", { ...result, notes: [] }), { warning: false, text: "Speed.mo written" });
    assert.deepEqual(outcomeMessage("Speed.mo", { ...result, notes: [note] }), { warning: true, text: `Speed.mo written. ${note}` });
    assert.deepEqual(outcomeMessage("Speed.mo", { ...result, errors: 1, notes: [note] }),
        { warning: true, text: `Speed.mo written, but 1 element of Speed could not be translated; see Problems. ${note}` });
});

test("offers the translation in the editor title, the context menus and the command palette", () => {
    const command = manifest.contributes.commands.find((c: { command: string }) => c.command === TRANSLATE_COMMAND);
    assert.ok(command, "the command is declared");
    assert.equal(command.icon, "$(play)", "the play button of the editor title");
    const menus = manifest.contributes.menus;
    // Not for the libraries and packages, which only a model can be.
    const notLibraries = ` && ${NOT_UNTRANSLATABLE}`;
    assert.deepEqual(menus["editor/title/run"],
        [{ command: TRANSLATE_COMMAND, when: "resourceLangId == crml" + notLibraries, group: "navigation" }]);
    assert.equal(menus["explorer/context"][0].when, "resourceExtname == .crml" + notLibraries);
    assert.equal(menus["editor/context"][0].when, "resourceLangId == crml" + notLibraries);
    assert.equal(menus["commandPalette"][0].when, "editorLangId == crml" + notLibraries);
    // Exporting externals stays offered: libraries have externals too.
    for (const menu of ["explorer/context", "editor/context", "commandPalette"]) {
        const exportEntry = menus[menu].find((m: { command: string }) => m.command === EXPORT_EXTERNALS_COMMAND);
        assert.ok(!exportEntry.when.includes(UNTRANSLATABLE_FILES), menu);
    }
    for (const setting of ["crml.translation.outputFolder", "crml.translation.within"]) {
        assert.equal(manifest.contributes.configuration.properties[setting].default, "", setting);
    }
});

test("names the externals file after the CRML file, next to the Modelica file, as the compiler does", () => {
    assert.equal(externalsFileName("/work/req/CoolingSystem_R.crml"), "CoolingSystem_R_externals.json");
    assert.equal(externalsFileName("/work/req/Speed.CRML"), "Speed_externals.json");
});

test("says what the externals file lists", () => {
    const none: ExternalsResult = { exported: true, classes: 0, externals: 0, sets: 0, instances: 0, requirements: 0 };
    assert.equal(externalsMessage("M_externals.json", none), "M_externals.json written, with nothing to bind");
    assert.equal(externalsMessage("C_externals.json", { ...none, classes: 1, sets: 1, requirements: 2 }),
        "C_externals.json written: 1 class, 1 external set, 2 requirements");
    assert.equal(externalsMessage("S_externals.json", { ...none, externals: 3, instances: 1 }),
        "S_externals.json written: 3 externals, 1 instance");
});

test("offers the export of externals in the context menus and the command palette, not the editor title", () => {
    const command = manifest.contributes.commands.find((c: { command: string }) => c.command === EXPORT_EXTERNALS_COMMAND);
    assert.ok(command, "the command is declared");
    assert.equal(command.category, "CRML");
    const menus = manifest.contributes.menus;
    const entry = (menu: string) => menus[menu].find((m: { command: string }) => m.command === EXPORT_EXTERNALS_COMMAND);
    assert.equal(entry("explorer/context")?.when, "resourceExtname == .crml");
    assert.equal(entry("editor/context")?.when, "resourceLangId == crml");
    assert.equal(entry("commandPalette")?.when, "editorLangId == crml");
    assert.equal(entry("editor/title/run"), undefined);
});
