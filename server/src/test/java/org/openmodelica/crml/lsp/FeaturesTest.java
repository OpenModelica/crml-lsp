package org.openmodelica.crml.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.DocumentSymbol;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.junit.jupiter.api.Test;
import org.openmodelica.crml.language.pretty.Misc;
import org.openmodelica.crml.model.metamodel.Sequence;

class FeaturesTest {
    static final String SRI = String.join("\n",
        "model SRI is FORM_L union {",
        "  Boolean normal_operation is external;",
        "  Real T is external;",
        "  // Req. 1: During normal operation, the system must maintain a temperature between 16°C to 30°C.",
        "  Boolean T_in_range is ((T >= 16) and (T <= 30));",
        "  Boolean req1 is ('during' normal_operation) 'ensure' T_in_range;",
        "",
        "  class Req_speed is {",
        "    Real v is external;",
        "    //Req. 3: To limit erosion and corrosion, the fluid velocity in the heat exchangers shall not exceed 6 m/s.",
        "    Boolean req3 is ('during' true) 'ensure' (v > 6.0);",
        "  };", // the publication listing has no ';' here, which the grammar requires
        "};");

    // ── Outline ──────────────────────────────────────────────

    @Test
    void outlinesModelsClassesAndVariables() {
        List<DocumentSymbol> symbols = DocumentSymbols.of(ParsedDocument.parse(SRI));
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

    // ── Diagnostics ──────────────────────────────────────────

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
        List<Diagnostic> diagnostics = diagnose(MEMBERS);
        assertEquals(1, diagnostics.size(), diagnostics.toString());
        assertEquals(DiagnosticSeverity.Warning, diagnostics.get(0).getSeverity());
        assertTrue(diagnostics.get(0).getMessage().getLeft().startsWith("The object of class Pump has no value for inlet"),
            diagnostics.toString());
        assertEquals(range(8, 13, 8, 36), diagnostics.get(0).getRange()); // new Pump (cav is false)
    }

    @Test
    void reportsAnUnresolvedMemberOnItsSegment() {
        List<Diagnostic> diagnostics = diagnose(MEMBERS.replace("p1.inlet.open", "p1.outlet.open"));
        assertEquals(1, diagnostics.stream().filter(d -> d.getSeverity() == DiagnosticSeverity.Error).count(),
            diagnostics.toString());
        Diagnostic error = diagnostics.stream().filter(d -> d.getSeverity() == DiagnosticSeverity.Error).findFirst().get();
        assertEquals(range(9, 18, 9, 24), error.getRange(), error.toString()); // outlet
    }

    @Test
    void acceptsTheSriExampleWithTheBundledFormL() {
        // 'during' and 'ensure' come from the bundled FORM-L library, which
        // declares itself FORML.
        assertEquals(List.of(), diagnose(SRI.replace("FORM_L union", "FORML union")));
        assertEquals(List.of(), unresolvedCalls(SRI.replace("FORM_L union", "FORML union")));
    }

    @Test
    void reportsLibrariesThatAreNotThere() {
        List<Diagnostic> diagnostics = diagnose(SRI);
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

    // ── Hover ────────────────────────────────────────────────

    static final String SPEED = String.join("\n",
        "model Speed is ETL union {",
        "  // The measured speed, in m/s.",
        "  Real v is external;",
        "  Real {} limits is {6.0, 8.0};",
        "  Boolean fast is v > 6.0;",
        "  Boolean c is fast 'implies' (v > 8.0);",
        "};");

    @Test
    void showsTheDeclarationOfAReferencedVariable() {
        String hover = hover(SPEED, 4, 18); // v in v > 6.0
        assertTrue(hover.startsWith("```crml\nReal v\n```"), hover);
        assertTrue(hover.contains("The measured speed, in m/s."), hover);
    }

    @Test
    void showsTheInferredTypeOfAnExpression() {
        assertEquals("```crml\nBoolean\n```\n\nType of the expression", hover(SPEED, 4, 20)); // >
        assertTrue(hover(SPEED, 3, 11).startsWith("```crml\nReal {} limits\n```"), hover(SPEED, 3, 11));
    }

    @Test
    void showsTheOperatorOfACall() {
        assertEquals("```crml\nTemplate b1 'implies' b2\n```\n\nLogical inference\n\nFrom ETL",
            hover(SPEED, 5, 22)); // 'implies'
    }

    @Test
    void showsTheOperatorAtEachOfItsKeywords() {
        String text = String.join("\n",
            "model Ticks is ETL union {",
            "  Clock C1 is external;",
            "  Period P1 is external;",
            "  Integer i_count_ticks_of_c1_inside_p1 is 'count' C1 'inside' P1;",
            "};");
        String count = "```crml\nOperator [ Integer ] 'count' Clock C 'inside' Period P\n```";
        assertTrue(hover(text, 3, 44).startsWith(count), hover(text, 3, 44)); // 'count'
        assertTrue(hover(text, 3, 55).startsWith(count), hover(text, 3, 55)); // 'inside'
        assertTrue(hover(text, 3, 52).startsWith("```crml\nClock C1\n```"), hover(text, 3, 52)); // C1
    }

    @Test
    void showsNothingInCommentsAndBetweenTokens() {
        assertEquals(null, hover(SPEED, 1, 8));
        assertEquals(null, hover(SPEED, 4, 19)); // the blank between v and >
    }

    static final String MEMBERS = String.join("\n",
        "model Members is {",
        "  class Valve is {",
        "    Boolean open is external;",
        "  };",
        "  class Pump is {",
        "    Boolean cav is external;",
        "    Valve inlet;",
        "  };",
        "  Pump p1 is new Pump (cav is false);",
        "  Boolean r is p1.inlet.open;",
        "  // Pressures, in pascals.",
        "  type Pressure is Quantity (SIUnit = \"Pa\");",
        "};");

    @Test
    void showsEachSegmentOfAPathOnItsOwn() {
        assertHover("```crml\nPump p1\n```", range(9, 15, 9, 17), hoverAt(MEMBERS, 9, 16)); // p1
        assertHover("```crml\nValve inlet\n```\n\nMember of class Pump", range(9, 18, 9, 23), hoverAt(MEMBERS, 9, 20)); // inlet
        assertHover("```crml\nBoolean open\n```\n\nMember of class Valve", range(9, 24, 9, 28), hoverAt(MEMBERS, 9, 26)); // open
        assertEquals(null, hoverAt(MEMBERS, 9, 17)); // the dot between p1 and inlet
    }

    @Test
    void showsThatAPathThroughASetIsASet() {
        String text = String.join("\n",
            "model Plant is {",
            "  class Pump is {",
            "    Boolean cav is external;",
            "  };",
            "  class Station is {",
            "    Pump {} pumps is external;",
            "  };",
            "  Station s is external;",
            "  Boolean {} c is s.pumps.cav;",
            "};");
        assertHover("```crml\nBoolean cav\n```\n\nMember of class Pump\n\nThe path is a set: `Boolean {}`",
            range(8, 26, 8, 29), hoverAt(text, 8, 27)); // cav
    }

    @Test
    void showsATypeDeclarationWithoutTheModelAroundIt() {
        assertHover("```crml\ntype Pressure is Quantity (SIUnit = \"Pa\")\n```\n\nPressures, in pascals.",
            range(11, 2, 11, 44), hoverAt(MEMBERS, 11, 9)); // Pressure
        assertHover("```crml\nSIUnit = \"Pa\"\n```\n\nParameter of type Pressure",
            range(11, 29, 11, 42), hoverAt(MEMBERS, 11, 31)); // SIUnit
    }

    @Test
    void showsTheModelAtItsNameOnly() {
        assertHover("```crml\nmodel Members\n```", range(0, 6, 0, 13), hoverAt(MEMBERS, 0, 8));
        assertEquals(null, hoverAt(MEMBERS, 0, 17)); // {
        assertEquals(null, hoverAt(MEMBERS, 3, 3)); // ; of class Valve
    }

    private static void assertHover(String text, Range range, Hover hover) {
        assertNotNull(hover, "no hover");
        assertEquals(text, hover.getContents().getRight().getValue());
        assertEquals(range, hover.getRange());
    }

    private static Range range(int startLine, int startCharacter, int endLine, int endCharacter) {
        return new Range(new Position(startLine, startCharacter), new Position(endLine, endCharacter));
    }

    /** The hover text at a line and character of a text, or null. */
    private static String hover(String text, int line, int character) {
        Hover hover = hoverAt(text, line, character);
        return hover == null ? null : hover.getContents().getRight().getValue();
    }

    /** The hover at a line and character of a text, or null. */
    private static Hover hoverAt(String text, int line, int character) {
        String uri = "file:///test/Document.crml";
        try {
            return ANALYZER.hover(uri, ParsedDocument.parse(text), new Position(line, character), true);
        } finally {
            ANALYZER.close(uri);
        }
    }

    // ── Completion ───────────────────────────────────────────

    @Test
    void suggestsDefinitionKindsAtTheStart() {
        assertEquals(List.of("library", "model", "package"), labels(""));
    }

    @Test
    void suggestsElementKeywordsInsideAModel() {
        List<String> labels = labels("model M is {\n  ");
        assertTrue(labels.containsAll(List.of("Boolean", "Real", "class", "Operator", "Template", "constant")), labels.toString());
        assertFalse(labels.contains("and"), labels.toString());
    }

    @Test
    void suggestsOperatorsAfterAnExpression() {
        List<String> labels = labels("model M is {\n  Boolean b is x ");
        assertTrue(labels.containsAll(List.of("and", "or")), labels.toString());
        assertFalse(labels.contains("class"), labels.toString());
    }

    @Test
    void completesTheWordBeingTyped() {
        assertTrue(labels("model M is {\n  Boo").contains("Boolean"));
    }

    @Test
    void suggestsNothingInCommentsAndStrings() {
        assertEquals(List.of(), labels("model M is {\n  // Boo"));
        assertEquals(List.of(), labels("model M is {\n  /* Boo|  */"));
        assertEquals(List.of(), labels("model M is {\n  String s is \"Boo|\";"));
    }

    /** Completion labels, sorted, at the | in the text, or at its end. */
    private static List<String> labels(String textWithCursor) {
        int cursor = textWithCursor.indexOf('|') < 0 ? textWithCursor.length() : textWithCursor.indexOf('|');
        String text = textWithCursor.replace("|", "");
        ParsedDocument document = ParsedDocument.parse(text);
        Position position = document.positions.positionOfOffset(cursor);
        return KeywordCompletion.at(document, position).stream().map(CompletionItem::getLabel).sorted().collect(Collectors.toList());
    }

    // ── Semantic tokens ──────────────────────────────────────

    @Test
    void highlightsLikeTheVsCodeExtension() {
        String[] lines = SRI.split("\n", -1);
        List<Integer> data = SemanticTokensProvider.of(ParsedDocument.parse(SRI)).getData();
        List<String> tokens = new ArrayList<>();
        int line = 0;
        int character = 0;
        for (int i = 0; i < data.size(); i += 5) {
            character = data.get(i) == 0 ? character + data.get(i + 1) : data.get(i + 1);
            line += data.get(i);
            tokens.add(line + " " + SemanticTokensProvider.TOKEN_TYPES.get(data.get(i + 3)) + " "
                + lines[line].substring(character, character + data.get(i + 2)));
        }
        // The same expectations as editors/vscode/test/lexical.test.ts.
        assertEquals(List.of(
            "0 keyword model", "0 keyword is", "0 keyword union",
            "1 type Boolean", "1 keyword is", "1 keyword external",
            "2 type Real", "2 keyword is", "2 keyword external",
            "3 comment " + lines[3].substring(2),
            "4 type Boolean", "4 keyword is", "4 keyword and",
            "5 type Boolean", "5 keyword is", "5 userOperator 'during'", "5 userOperator 'ensure'",
            "7 keyword class", "7 keyword is",
            "8 type Real", "8 keyword is", "8 keyword external",
            "9 comment " + lines[9].substring(4),
            "10 type Boolean", "10 keyword is", "10 userOperator 'during'", "10 userOperator 'ensure'"), tokens);
    }

    // ── Positions ────────────────────────────────────────────

    @Test
    void convertsCodePointsToUtf16AcrossLineBreaks() {
        Positions positions = new Positions("/* 😀 */\r\nx\ry");
        assertEquals(new Position(0, 8), positions.position(7)); // after the comment: the emoji counts twice
        assertEquals(new Position(1, 0), positions.position(9)); // x, after \r\n
        assertEquals(new Position(2, 0), positions.position(11)); // y, after \r
        assertEquals(10, positions.offset(new Position(1, 0)));
        assertEquals(11, positions.offset(new Position(1, 99))); // clamped to the end of line 1
    }
}
