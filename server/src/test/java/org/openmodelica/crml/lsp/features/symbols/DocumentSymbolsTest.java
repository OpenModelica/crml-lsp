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

    private static List<String> render(List<DocumentSymbol> symbols, String indent) {
        List<String> lines = new ArrayList<>();
        for (DocumentSymbol symbol : symbols) {
            lines.add(indent + symbol.getKind() + " " + symbol.getName() + " (" + symbol.getDetail() + ")");
            lines.addAll(render(symbol.getChildren(), indent + "  "));
        }
        return lines;
    }
}
