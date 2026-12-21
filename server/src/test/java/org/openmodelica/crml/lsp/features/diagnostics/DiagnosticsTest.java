package org.openmodelica.crml.lsp.features.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.junit.jupiter.api.Test;
import org.openmodelica.crml.language.pretty.Misc;
import org.openmodelica.crml.lsp.Samples;
import org.openmodelica.crml.lsp.analysis.Analyzer;
import org.openmodelica.crml.lsp.document.ParsedDocument;
import org.openmodelica.crml.model.metamodel.Sequence;

/** The problems reported on a document. */
class DiagnosticsTest {
    @Test
    void reportsSyntaxErrorsAtTheOffendingToken() {
        List<Diagnostic> diagnostics = diagnose("model M is {\n  Boolean b is ;\n};");
        assertEquals(1, diagnostics.size(), diagnostics.toString());
        assertEquals(DiagnosticSeverity.Error, diagnostics.get(0).getSeverity());
        assertEquals(new Range(new Position(1, 15), new Position(1, 16)), diagnostics.get(0).getRange());
    }

    @Test
    void reportsCharactersTheLexerCannotMatch() {
        List<Diagnostic> diagnostics = diagnose("model M is {\n  Boolean b is true; ¤\n};");
        assertTrue(diagnostics.stream().anyMatch(d -> d.getRange().equals(new Range(new Position(1, 21), new Position(1, 22)))),
            diagnostics.toString());
    }

    @Test
    void reportsNamesThatCannotBeResolvedWhereTheyAreUsed() {
        List<Diagnostic> diagnostics = diagnose("model M is {\n  Boolean b is c;\n};");
        assertEquals(1, diagnostics.size(), diagnostics.toString());
        assertEquals("Unresolved reference 'c' (VariableReference.variable)", diagnostics.get(0).getMessage().getLeft());
        assertEquals("UNRESOLVED_REFERENCE", diagnostics.get(0).getCode().getLeft());
        assertEquals(new Range(new Position(1, 15), new Position(1, 16)), diagnostics.get(0).getRange());
    }

    @Test
    void reportsAProblemWithAConstructorOnTheWholeCall() {
        List<Diagnostic> diagnostics = diagnose(Samples.MEMBERS);
        assertEquals(1, diagnostics.size(), diagnostics.toString());
        assertEquals(DiagnosticSeverity.Warning, diagnostics.get(0).getSeverity());
        assertTrue(diagnostics.get(0).getMessage().getLeft().startsWith("The object of class Pump has no value for inlet"),
            diagnostics.toString());
        assertEquals(range(8, 13, 8, 36), diagnostics.get(0).getRange()); // new Pump (cav is false)
    }

    @Test
    void reportsAnUnresolvedMemberOnItsSegment() {
        List<Diagnostic> diagnostics = diagnose(Samples.MEMBERS.replace("p1.inlet.open", "p1.outlet.open"));
        assertEquals(1, diagnostics.stream().filter(d -> d.getSeverity() == DiagnosticSeverity.Error).count(),
            diagnostics.toString());
        Diagnostic error = diagnostics.stream().filter(d -> d.getSeverity() == DiagnosticSeverity.Error).findFirst().get();
        assertEquals(range(9, 18, 9, 24), error.getRange(), error.toString()); // outlet
    }

    @Test
    void acceptsTheSriExampleWithTheBundledFormL() {
        // 'during' and 'ensure' come from the bundled FORM-L library, which
        // declares itself FORML.
        assertEquals(List.of(), diagnose(Samples.SRI.replace("FORM_L union", "FORML union")));
        assertEquals(List.of(), unresolvedCalls(Samples.SRI.replace("FORM_L union", "FORML union")));
    }

    @Test
    void reportsLibrariesThatAreNotThere() {
        List<Diagnostic> diagnostics = diagnose(Samples.SRI);
        assertEquals(1, diagnostics.size(), diagnostics.toString());
        assertEquals("No file declares the dependency FORM_L", diagnostics.get(0).getMessage().getLeft());
        assertEquals(new Range(new Position(0, 13), new Position(0, 19)), diagnostics.get(0).getRange());
    }

    @Test
    void usesTheOperatorsOfTheBundledEtl() {
        String text = "model M is ETL union {\n  Boolean a is external;\n  Boolean b is external;\n"
            + "  Boolean c is a 'implies' b;\n  Clock k is a 'becomes true';\n};";
        assertEquals(List.of(), diagnose(text));
        assertEquals(List.of(), unresolvedCalls(text));
    }

    @Test
    void reportsCallsOfUnknownOperators() {
        String text = "model M is ETL union {\n  Boolean b is 'nonsense' true;\n};";
        assertEquals(1, unresolvedCalls(text).size());
        List<Diagnostic> diagnostics = diagnose(text);
        assertEquals(1, diagnostics.size(), diagnostics.toString());
        assertEquals("OPERATOR_CALL", diagnostics.get(0).getCode().getLeft());
        assertTrue(diagnostics.get(0).getMessage().getLeft().startsWith(Diagnostics.UNRESOLVED_CALL),
            diagnostics.get(0).getMessage().getLeft());
        assertEquals(new Range(new Position(1, 15), new Position(1, 25)), diagnostics.get(0).getRange());
    }

    @Test
    void seesOtherOpenDocuments() {
        String library = "file:///test/Mine.crml";
        try {
            ANALYZER.diagnose(library, ParsedDocument.parse("library Mine is {\n  Operator [Boolean] 'twice' Boolean b = b and b;\n};"));
            assertEquals(List.of(), diagnose("model M is Mine union {\n  Boolean b is 'twice' true;\n};"));
        } finally {
            ANALYZER.close(library);
        }
        assertEquals("No file declares the dependency Mine",
            diagnose("model M is Mine union {\n  Boolean b is true;\n};").get(0).getMessage().getLeft());
    }

    private static final Analyzer ANALYZER = new Analyzer();

    /** Analyses a text as the server does, then forgets it again. */
    static List<Diagnostic> diagnose(String text) {
        String uri = "file:///test/Document.crml";
        try {
            return ANALYZER.diagnose(uri, ParsedDocument.parse(text));
        } finally {
            ANALYZER.close(uri);
        }
    }

    /** The operator calls of a text that name no operator in scope. */
    static List<String> unresolvedCalls(String text) {
        String uri = "file:///test/Document.crml";
        try {
            ANALYZER.diagnose(uri, ParsedDocument.parse(text));
            List<String> calls = new ArrayList<>();
            ANALYZER.root(uri).eAllContents().forEachRemaining(object -> {
                if (object instanceof Sequence && !(object.eContainer() instanceof Sequence)) {
                    calls.add(Misc.pretty((Sequence) object));
                }
            });
            return calls;
        } finally {
            ANALYZER.close(uri);
        }
    }

    private static Range range(int startLine, int startCharacter, int endLine, int endCharacter) {
        return new Range(new Position(startLine, startCharacter), new Position(endLine, endCharacter));
    }
}
