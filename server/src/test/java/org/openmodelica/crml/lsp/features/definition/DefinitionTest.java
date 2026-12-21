package org.openmodelica.crml.lsp.features.definition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.eclipse.lsp4j.LocationLink;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.junit.jupiter.api.Test;
import org.openmodelica.crml.lsp.Samples;
import org.openmodelica.crml.lsp.analysis.Analyzer;
import org.openmodelica.crml.lsp.document.ParsedDocument;

class DefinitionTest {
    private static final Analyzer ANALYZER = new Analyzer();
    private static final String URI = "file:///test/Plant.crml";
    private static final String ETL = "crml-library:/ETL.crml";
    private static final String FORML = "crml-library:/FORML.crml";

    static final String PLANT = String.join("\n",
        "model Plant is ETL union {",                                   // 0
        "  class Valve is {",                                           // 1
        "    Boolean open is external;",                                // 2
        "  };",                                                         // 3
        "  class Pump is {",                                            // 4
        "    Boolean cav is external;",                                 // 5
        "    Valve inlet;",                                             // 6
        "  };",                                                         // 7
        "  class BigPump is {",                                         // 8
        "    Real temp is external;",                                   // 9
        "  } extends Pump;",                                            // 10
        "  Pump p1 is new Pump (cav is false);",                        // 11
        "  Boolean r is p1.inlet.open;",                                // 12
        "  Boolean s is r 'implies' p1.cav;",                           // 13
        "  type Pressure is Quantity (SIUnit = \"Pa\");",               // 14
        "  type PressureBar is Pressure (userUnit = \"bar\") alias bar;", // 15
        "};");

    // ── In the document ──────────────────────────────────────

    @Test
    void goesToTheVariableAReferenceNames() {
        LocationLink link = single(PLANT, 13, 15); // r
        assertEquals(URI, link.getTargetUri());
        assertEquals(range(12, 10, 12, 11), link.getTargetSelectionRange());
        assertEquals(range(12, 2, 12, 29), link.getTargetRange()); // the whole declaration
        assertEquals(range(13, 15, 13, 16), link.getOriginSelectionRange());
    }

    @Test
    void goesToTheDeclarationOfEachSegmentOfAPath() {
        assertTarget(URI, range(11, 7, 11, 9), single(PLANT, 12, 16)); // p1 → Pump p1
        assertTarget(URI, range(6, 10, 6, 15), single(PLANT, 12, 20)); // inlet → Valve inlet
        assertTarget(URI, range(2, 12, 2, 16), single(PLANT, 12, 25)); // open → Boolean open
        assertTarget(URI, range(5, 12, 5, 15), single(PLANT, 13, 31)); // cav → Boolean cav
        assertEquals(List.of(), definition(PLANT, 12, 17)); // the dot
    }

    @Test
    void goesToClassesAndTypes() {
        Range pump = range(4, 8, 4, 12);
        assertTarget(URI, pump, single(PLANT, 11, 3));  // the type of p1
        assertTarget(URI, pump, single(PLANT, 11, 18)); // the class constructed
        assertTarget(URI, pump, single(PLANT, 10, 13)); // the superclass of BigPump
        assertTarget(URI, range(1, 8, 1, 13), single(PLANT, 6, 6)); // the type of a member
        assertTarget(URI, range(14, 7, 14, 15), single(PLANT, 15, 24)); // the type PressureBar is based on
    }

    @Test
    void goesToTheMemberAConstructorBinds() {
        assertTarget(URI, range(5, 12, 5, 15), single(PLANT, 11, 24)); // cav in (cav is false)
    }

    @Test
    void goesFromADeclarationToItself() {
        assertTarget(URI, range(11, 7, 11, 9), single(PLANT, 11, 8)); // p1
        assertTarget(URI, range(4, 8, 4, 12), single(PLANT, 4, 9));   // class Pump
    }

    @Test
    void findsNothingForBuiltInsKeywordsAndBlanks() {
        assertEquals(List.of(), definition(PLANT, 5, 6));   // Boolean
        assertEquals(List.of(), definition(PLANT, 11, 14)); // new
        assertEquals(List.of(), definition(PLANT, 11, 31)); // false
        assertEquals(List.of(), definition(PLANT, 11, 1));  // blank
    }

    // ── Elsewhere ────────────────────────────────────────────

    @Test
    void goesIntoTheBundledLibraries() {
        LocationLink operator = single(PLANT, 13, 20); // 'implies'
        assertEquals(ETL, operator.getTargetUri());
        assertEquals(lineOf(Analyzer.libraryText(ETL), "Template b1 'implies' b2"),
            operator.getTargetSelectionRange().getStart().getLine());
        assertEquals(range(13, 17, 13, 26), operator.getOriginSelectionRange());

        int library = lineOf(Analyzer.libraryText(ETL), "library ETL is");
        assertTarget(ETL, range(library, 8, library, 11), single(PLANT, 0, 16)); // the dependency ETL
    }

    @Test
    void goesIntoOtherOpenDocuments() {
        String library = "file:///test/L.crml";
        ANALYZER.diagnose(library, ParsedDocument.parse("library L is {\n  Operator [Boolean] 'twice' Boolean b = b and b;\n};"));
        try {
            String model = "model M is L union {\n  Boolean a is external;\n  Boolean b is 'twice' a;\n};";
            assertEquals(library, single(model, 2, 17).getTargetUri()); // 'twice'
            assertTarget(library, range(0, 8, 0, 9), single(model, 0, 11)); // the dependency L
        } finally {
            ANALYZER.close(library);
        }
    }

    @Test
    void answersInABundledLibraryOpenAsADocumentWithoutReloadingIt() {
        String text = Analyzer.libraryText(FORML);
        int union = lineOf(text, "\tETL union");
        LocationLink link = ANALYZER.definition(FORML, ParsedDocument.parse(text), new Position(union, 2)).get(0);
        assertEquals(ETL, link.getTargetUri());
        assertEquals(List.of(), ANALYZER.diagnose(FORML, ParsedDocument.parse(text)), "the server's own problems");

        ANALYZER.close(FORML);
        // Still there: a model can use it, and its operators.
        assertEquals(List.of(), ANALYZER.diagnose(URI, ParsedDocument.parse(Samples.SRI.replace("FORM_L union", "FORML union"))));
        ANALYZER.close(URI);
    }

    @Test
    void servesOnlyTheTextOfBundledLibraries() {
        assertTrue(Analyzer.libraryText(ETL).contains("library ETL is"));
        assertEquals(null, Analyzer.libraryText("crml-library:/Other.crml"));
        assertEquals(null, Analyzer.libraryText("file:///test/ETL.crml"));
    }

    // ── Helpers ──────────────────────────────────────────────

    private static List<LocationLink> definition(String text, int line, int character) {
        try {
            return ANALYZER.definition(URI, ParsedDocument.parse(text), new Position(line, character));
        } finally {
            ANALYZER.close(URI);
        }
    }

    private static LocationLink single(String text, int line, int character) {
        List<LocationLink> links = definition(text, line, character);
        assertEquals(1, links.size(), "at " + line + ":" + character + ": " + links);
        return links.get(0);
    }

    private static void assertTarget(String uri, Range selection, LocationLink link) {
        assertEquals(uri, link.getTargetUri(), link.toString());
        assertEquals(selection, link.getTargetSelectionRange(), link.toString());
    }

    private static Range range(int startLine, int startCharacter, int endLine, int endCharacter) {
        return new Range(new Position(startLine, startCharacter), new Position(endLine, endCharacter));
    }

    /** The 0-based line that starts with {@code start}, ignoring indentation unless it is part of it. */
    private static int lineOf(String text, String start) {
        String[] lines = text.split("\r\n|\r|\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].startsWith(start) || lines[i].strip().startsWith(start)) return i;
        }
        throw new AssertionError("no line starts with " + start);
    }
}
