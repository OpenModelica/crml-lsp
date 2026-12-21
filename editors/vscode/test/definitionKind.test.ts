import assert from "node:assert/strict";
import { test } from "node:test";
import { contextValues, definitionKind, untranslatable } from "../src/definitionKind.js";

test("reads what a file declares from its first word, after comments", () => {
    assert.equal(definitionKind("model M is {\n};"), "model");
    assert.equal(definitionKind("library L is {\n};"), "library");
    assert.equal(definitionKind("package P is {\n};"), "package");
    assert.equal(definitionKind("// Requirements of the pump.\n/* draft */\n\n  library ETL is {"), "library");
    assert.equal(definitionKind("library"), "library", "while the rest is not written yet");
});

test("says nothing of a file that does not start with a definition yet", () => {
    assert.equal(definitionKind(""), undefined);
    assert.equal(definitionKind("// nothing yet\n"), undefined);
    assert.equal(definitionKind("M is {};"), undefined);
    assert.equal(definitionKind("models M is {};"), undefined, "a word, not the keyword");
    assert.equal(definitionKind("class C is {};"), undefined);
});

test("leaves translation out only for files that are sure not to be models", () => {
    assert.equal(untranslatable("library"), true);
    assert.equal(untranslatable("package"), true);
    assert.equal(untranslatable("model"), false);
    assert.equal(untranslatable(undefined), false, "a new file keeps the command");
});

test("lists a file by its URI and by the path a remote window matches it by", () => {
    // In WSL the extension sees file:///home/…; the window, vscode-remote://wsl+…/home/…, whose resourcePath is the path.
    const local = { scheme: "file", path: "/home/u/L.crml", fsPath: "/home/u/L.crml", toString: () => "file:///home/u/L.crml" };
    assert.deepEqual(contextValues(local), ["file:///home/u/L.crml", "/home/u/L.crml"]);
    const windows = { scheme: "file", path: "/c:/work/L.crml", fsPath: "c:\\work\\L.crml", toString: () => "file:///c%3A/work/L.crml" };
    assert.deepEqual(contextValues(windows), ["file:///c%3A/work/L.crml", "c:\\work\\L.crml"]);
    const untitled = { scheme: "untitled", path: "Untitled-1", fsPath: "Untitled-1", toString: () => "untitled:Untitled-1" };
    assert.deepEqual(contextValues(untitled), ["untitled:Untitled-1", "Untitled-1"]);
});
