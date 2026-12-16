package org.openmodelica.crml.lsp.features.externals;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.openmodelica.crml.lsp.Samples;
import org.openmodelica.crml.lsp.analysis.Analyzer;
import org.openmodelica.crml.lsp.document.ParsedDocument;

class ExternalsTest {
    private static final Analyzer ANALYZER = new Analyzer();

    private static Externals.Outcome export(String uri, String text) {
        try {
            return ANALYZER.externals(uri, ParsedDocument.parse(text));
        } finally {
            ANALYZER.close(uri);
        }
    }

    @Test
    void exportsWhatTheCompilersCommandLineWrites() throws IOException {
        // The model and its externals file are those of the compiler's tests
        // (test-resources, testModels/externals), which OMEdit reads.
        Externals.Outcome outcome = export("file:///test/CoolingSystem_R.crml", resource("CoolingSystem_R.crml"));
        Externals.Result result = outcome.result;
        assertTrue(result.exported, result.message);
        assertNull(result.message);
        assertEquals("CoolingSystem_R", result.name);
        assertEquals(resource("CoolingSystem_R_externals.json"), result.json);
        assertEquals(1, result.classes);
        assertEquals(0, result.externals);
        assertEquals(1, result.sets);
        assertEquals(0, result.instances);
        assertEquals(1, result.requirements);
        assertEquals(0, outcome.diagnostics.size(), outcome.diagnostics.toString());
    }

    @Test
    void recordsTheFileNameAsWritten() {
        Externals.Result result = export("file:///test/My%20Speed.crml", Samples.SPEED).result;
        assertTrue(result.exported, result.message);
        assertTrue(result.json.contains("\"model\": \"Speed\""), result.json);
        assertTrue(result.json.contains("\"source\": \"My Speed.crml\""), result.json);
        assertEquals(1, result.externals);
        assertEquals(2, result.requirements);
    }

    @Test
    void exportsALibraryToo() {
        Externals.Result result = export("file:///test/Parts.crml",
            "library Parts is {\n  class Valve is {\n    Boolean open is external;\n  };\n};").result;
        assertTrue(result.exported, result.message);
        assertEquals("Parts", result.name);
        assertEquals(1, result.classes);
    }

    @Test
    void refusesFilesWithErrors() {
        Externals.Outcome syntax = export("file:///test/M.crml", "model M is {\n  Boolean b is ;\n};");
        assertFalse(syntax.result.exported);
        assertEquals("The file has syntax errors; fix them first.", syntax.result.message);
        assertEquals(1, syntax.diagnostics.size());

        Externals.Outcome unresolved = export("file:///test/M.crml", "model M is {\n  Boolean b is c;\n};");
        assertFalse(unresolved.result.exported);
        assertEquals("The file has errors; fix them first.", unresolved.result.message);
        assertEquals("UNRESOLVED_REFERENCE", unresolved.diagnostics.get(0).getCode().getLeft());
    }

    @Test
    void refusesTheBundledLibraries() {
        Externals.Result result = ANALYZER.externals("crml-library:/ETL.crml", ParsedDocument.parse("")).result;
        assertFalse(result.exported);
        assertEquals("This is a library bundled with the language server: it has no externals to bind.", result.message);
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = ExternalsTest.class.getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
