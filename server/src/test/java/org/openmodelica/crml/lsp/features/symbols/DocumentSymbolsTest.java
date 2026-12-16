package org.openmodelica.crml.lsp.features.symbols;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.junit.jupiter.api.Test;
import org.openmodelica.crml.lsp.Samples;
import org.openmodelica.crml.lsp.document.ParsedDocument;

/** The outline of a document. */
class DocumentSymbolsTest {
    @Test
    void outlinesModelsClassesAndVariables() {
        List<DocumentSymbol> symbols = DocumentSymbols.of(ParsedDocument.parse(Samples.SRI));
        assertEquals(List.of(
            "Module SRI (model)",
            "  Variable normal_operation (Boolean)",
            "  Variable T (Real)",
            "  Variable T_in_range (Boolean)",
            "  Variable req1 (Boolean)",
            "  Class Req_speed (class)",
            "    Field v (Real)",
            "    Field req3 (Boolean)"), render(symbols, ""));
        assertEquals(new Range(new Position(7, 8), new Position(7, 17)), symbols.get(0).getChildren().get(4).getSelectionRange());
    }

    @Test
    void namesOperatorsByTheirCallShape() {
        String text = "library L is {\n  Operator [Boolean] 'during' Boolean b = b;\n  Operator [Boolean] Boolean a 'ensure' Boolean b = a and b;\n};";
        assertEquals(List.of(
            "Package L (library)",
            "  Operator 'during' b (Operator [Boolean])",
            "  Operator a 'ensure' b (Operator [Boolean])"), render(DocumentSymbols.of(ParsedDocument.parse(text)), ""));
    }

    @Test
    void outlinesTypesWithTheTypeTheyAreBasedOn() {
        String text = "library U is {\n  type Pressure is Quantity (SIUnit = \"Pa\");\n"
            + "  type PressureBar is Pressure (userUnit = \"bar\", rate = 1.e5, offset = 0) alias bar;\n};";
        ParsedDocument document = ParsedDocument.parse(text);
        assertEquals(List.of(), document.errors.stream().map(e -> e.message).collect(Collectors.toList()));
        List<DocumentSymbol> symbols = DocumentSymbols.of(document);
        assertEquals(List.of(
            "Package U (library)",
            "  Struct Pressure (type is Quantity)",
            "  Struct PressureBar (type is Pressure)"), render(symbols, ""));
        assertEquals(new Range(new Position(1, 7), new Position(1, 15)), symbols.get(0).getChildren().get(0).getSelectionRange());
    }

    @Test
    void outlinesWhatItCanWhileTheDocumentHasErrors() {
        String text = "model M is {\n  Boolean a is true;\n  Boolean b is ;\n  Real c is 1.0;\n};";
        List<String> outline = render(DocumentSymbols.of(ParsedDocument.parse(text)), "");
        assertEquals("Module M (model)", outline.get(0));
        assertTrue(outline.contains("  Variable a (Boolean)"), outline.toString());
        assertTrue(outline.contains("  Variable c (Real)"), outline.toString());
    }

    @Test
    void leavesOutAMemberWhoseNameIsNotWrittenYet() {
        // The parser leaves an id that matched nothing, whose start is the }.
        String text = "library L is {\n  class K is {\n    Boolean\n  };\n};";
        assertEquals(List.of("Package L (library)", "  Class K (class)"),
            render(DocumentSymbols.of(ParsedDocument.parse(text)), ""));
    }

    /**
     * VS Code rejects the whole outline if a symbol has an empty name, or a
     * selection outside its range ("name must not be falsy"). Checked for
     * every text on the way to complete ones: each cut after every
     * character, alone and closed with a };.
     */
    @Test
    void neverOutlinesASymbolTheClientRejects() {
        String library = String.join("\n",
            "library Parts is {",
            "  // A valve.",
            "  class Valve is {",
            "    Boolean open is external;",
            "    Real {} flows = external;",
            "  } extends Part, Other (x is 1);",
            "  type Pressure is Real (SIUnit = \"Pa\") alias p;",
            "  Operator [ Boolean ] 'during' Boolean b = b;",
            "  Operator [ Boolean ] Boolean a 'ensure' Boolean b = a and b;",
            "  Operator [ Real ] twice(Real x) = 2 * x;",
            "  Template b1 'implies' b2 = not b1 or b2;",
            "  constant Integer n is 3;",
            "};");
        List<String> rejected = new ArrayList<>();
        for (String text : List.of(library, Samples.SRI, Samples.MEMBERS)) {
            for (int cut = 0; cut <= text.length(); cut++) {
                String prefix = text.substring(0, cut);
                for (String candidate : List.of(prefix, prefix + "\n};")) {
                    check(DocumentSymbols.of(ParsedDocument.parse(candidate)), candidate, rejected);
                }
            }
        }
        assertEquals(List.of(), rejected.stream().limit(5).collect(Collectors.toList()));
    }

    private static void check(List<DocumentSymbol> symbols, String text, List<String> rejected) {
        for (DocumentSymbol symbol : symbols) {
            if (symbol.getName() == null || symbol.getName().isEmpty()) {
                rejected.add("empty name in: " + text);
            } else if (!contains(symbol.getRange(), symbol.getSelectionRange())) {
                rejected.add("selection of " + symbol.getName() + " outside its range in: " + text);
            }
            check(symbol.getChildren(), text, rejected);
        }
    }

    private static boolean contains(Range outer, Range inner) {
        return !before(inner.getStart(), outer.getStart()) && !before(outer.getEnd(), inner.getEnd());
    }

    private static boolean before(Position a, Position b) {
        return a.getLine() < b.getLine() || a.getLine() == b.getLine() && a.getCharacter() < b.getCharacter();
    }

    private static List<String> render(List<DocumentSymbol> symbols, String indent) {
        List<String> lines = new ArrayList<>();
        for (DocumentSymbol symbol : symbols) {
            lines.add(indent + symbol.getKind() + " " + symbol.getName() + " (" + symbol.getDetail() + ")");
            lines.addAll(render(symbol.getChildren(), indent + "  "));
        }
        return lines;
    }
}
