import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { test } from "node:test";

const manifest = JSON.parse(readFileSync(join(__dirname, "..", "package.json"), "utf8"));

test("CRML completion is asked for with Ctrl+Space, and by the dot of a path only", () => {
    const crml = manifest.contributes.configurationDefaults["[crml]"];
    assert.deepEqual(crml["editor.quickSuggestions"], { other: "off", comments: "off", strings: "off" });
    // The server's only trigger character is the dot, and it answers only after a path.
    assert.equal(crml["editor.suggestOnTriggerCharacters"], true);
    assert.equal(crml["editor.wordBasedSuggestions"], "off", "no words of the document mixed in");
});
