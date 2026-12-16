package org.openmodelica.crml.lsp.features.completion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemKind;
import org.eclipse.lsp4j.CompletionList;
import org.eclipse.lsp4j.InsertTextFormat;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.TextEdit;
import org.junit.jupiter.api.Test;
import org.openmodelica.crml.lsp.analysis.Analyzer;
import org.openmodelica.crml.lsp.document.ParsedDocument;
import org.openmodelica.crml.lsp.scope.ScopeSnapshot;

/** Completion: texts with the cursor written as {@code |}. */
class CompletionTest {
    private static final Analyzer ANALYZER = new Analyzer();
    private static final String URI = "file:///test/Completion.crml";

    private static final String HEAD = "model M is FORML union {\n  Boolean b is external;\n  Periods P is external;\n";

    // ── Where a value starts ─────────────────────────────────

    @Test
    void listsTheCodeOfTheTypeDeclaredFirstThenConstructsThenWords() {
        List<CompletionItem> items = complete(HEAD + "  Boolean r is |\n};");
        List<String> labels = labels(items);

        int ensure = labels.indexOf("P 'ensure' b");       // the code, a Boolean, taking a left operand
        int id = labels.indexOf("'id' b");                 // the code, a Boolean
        int value = labels.indexOf("b");                   // the code, a Boolean value
        int during = labels.indexOf("'during' b");         // the code, of another type
        int periods = labels.indexOf("P");                 // the code, a value of another type
        int form = labels.indexOf("if … then … else …");   // a construct of the language
        int truth = labels.indexOf("true");                // a value of the language
        int keyword = labels.indexOf("not");               // a keyword
        List<Integer> order = List.of(ensure, id, value, during, periods, form, truth, keyword);
        assertTrue(order.stream().allMatch(i -> i >= 0), labels::toString);
        assertEquals(order.stream().sorted().collect(Collectors.toList()), order, labels::toString);
        assertEquals("${1:P} 'ensure' ${2:b}", edit(item(items, "P 'ensure' b")).getNewText());
        assertEquals("'during' ${1:b}", edit(item(items, "'during' b")).getNewText());
        assertEquals(InsertTextFormat.Snippet, item(items, "'during' b").getInsertTextFormat());
    }

    @Test
    void listsTheCodeThenConstructsThenWordsThenTokensWhereADeclarationStarts() {
        List<String> labels = labels(complete("model M is {\n  class Pump is { Real v is external; };\n  |\n};"));
        int pump = labels.indexOf("Pump");         // the code: Pump name is new Pump;
        int real = labels.indexOf("Real");         // a construct: Real name is value;
        int template = labels.indexOf("Template"); // a construct, after it by name
        int constant = labels.indexOf("constant"); // a keyword
        int brace = labels.indexOf("}");           // a token of the grammar
        List<Integer> order = List.of(pump, real, template, constant, brace);
        assertTrue(order.stream().allMatch(i -> i >= 0), labels::toString);
        assertEquals(order.stream().sorted().collect(Collectors.toList()), order, labels::toString);
    }

    @Test
    void listsOperatorsTemplatesAndClassesFirstInALibrary() {
        List<String> labels = labels(complete(LIBRARY + "  |\n};"));
        assertEquals(List.of("Operator", "Operator …", "Template", "class"), labels.subList(0, 4), labels::toString);
        // Then the rest, in the usual order: the code first.
        assertEquals("Valve", labels.get(4), labels::toString);
        // Without snippets too: the words alone.
        List<String> plain = labels(complete(LIBRARY + "  |\n};", new CompletionEngine.ClientSupport(false, false, false)));
        assertEquals(List.of("Operator", "Template", "class"), plain.subList(0, 3), plain::toString);
    }

    @Test
    void listsTheCodeFirstInAModelStill() {
        List<String> labels = labels(complete("model M is {\n  class Pump is { Real v is external; };\n  |\n};"));
        assertEquals("Pump", labels.get(0), labels::toString);
        assertTrue(labels.indexOf("Boolean") < labels.indexOf("Operator"), "by name within the constructs: " + labels);
        // Nor inside an expression of a library.
        List<String> value = labels(complete(LIBRARY + "  Boolean b is |\n};"));
        assertFalse(value.subList(0, 3).contains("Operator"), value::toString);
    }

    @Test
    void proposesEachOverloadOnce() {
        List<String> labels = labels(complete(HEAD + "  Boolean r is |\n};"));
        long checkCount = labels.stream().filter(l -> l.startsWith("P 'check count' E")).count();
        assertEquals(6, checkCount, labels::toString);
    }

    @Test
    void leavesOutTheVariableBeingDefined() {
        List<String> labels = labels(complete(HEAD + "  Boolean r is |\n};"));
        assertTrue(labels.contains("b") && labels.contains("P"), labels::toString);
        assertFalse(labels.contains("r"), labels::toString);
    }

    @Test
    void insertsTheBuiltInFormsWhole() {
        List<CompletionItem> items = complete(HEAD + "  Boolean r is |\n};");
        assertEquals("if ${1:condition} then ${2:value} else ${3:otherwise}",
            edit(item(items, "if … then … else …")).getNewText());
        assertFalse(labels(items).contains("if"), "the keyword is replaced by the form");
    }

    @Test
    void ranksOperatorsOfTheDeclaredTypeFirst() {
        List<String> labels = labels(complete(HEAD + "  Clock c is |\n};"));
        // Both take an operand on their left; 'becomes true' gives a Clock, 'ensure' a Boolean.
        assertTrue(labels.indexOf("b 'becomes true'") < labels.indexOf("P 'ensure' b"), labels::toString);
        labels = labels(complete(HEAD + "  Boolean r is |\n};"));
        assertTrue(labels.indexOf("P 'ensure' b") < labels.indexOf("b 'becomes true'"), labels::toString);
    }

    @Test
    void readsTheDeclaredTypeAfterAnEqualsSign() {
        // A variable can be defined with = instead of is.
        List<String> labels = labels(complete(HEAD + "  Clock c = |\n};"));
        assertTrue(labels.indexOf("b 'becomes true'") < labels.indexOf("P 'ensure' b"), labels::toString);
        labels = labels(complete("model M is FORML union {\n  class K = {\n    Boolean b = external;\n"
            + "    Periods P = external;\n    Clock c = |\n  };\n};"));
        assertTrue(labels.indexOf("b 'becomes true'") < labels.indexOf("P 'ensure' b"), labels::toString);
    }

    @Test
    void ranksTheDocumentsOwnOperatorsFirst() {
        List<String> labels = labels(complete(HEAD
            + "  Operator [ Boolean ] 'mine' Boolean x = x;\n  Boolean r is |\n};"));
        assertTrue(labels.indexOf("'mine' x") < labels.indexOf("'during' b"), labels::toString);
    }

    @Test
    void proposesTheBooleanValuesWithTheValuesInScope() {
        List<CompletionItem> items = complete(HEAD + "  Boolean r is |\n};");
        List<String> labels = labels(items);
        assertEquals(CompletionItemKind.Constant, item(items, "true").getKind());
        assertEquals(1, labels.stream().filter("true"::equals).count(), "not again as a keyword");
        assertTrue(labels.indexOf("P") < labels.indexOf("true"), "the code before the language: " + labels);
        assertTrue(labels.indexOf("undefined") < labels.indexOf("not"), "values before keywords: " + labels);
    }

    // ── After a value ────────────────────────────────────────

    @Test
    void continuesAValueWithTheRestOfAnOperator() {
        List<CompletionItem> items = complete(HEAD + "  Boolean r is P |\n};");
        List<String> labels = labels(items);
        assertEquals("'ensure' ${1:b}", edit(item(items, "P 'ensure' b")).getNewText());
        assertFalse(labels.contains("'during' b"), "an operator without a left operand cannot follow a value");
        assertTrue(labels.contains("and"), labels::toString);
        assertTrue(labels.indexOf("P 'ensure' b") < labels.indexOf("and"), labels::toString);
    }

    @Test
    void replacesAQuotedKeywordBeingTyped() {
        String text = HEAD + "  Boolean r is P 'ens|\n};";
        List<CompletionItem> items = complete(text);
        CompletionItem ensure = item(items, "P 'ensure' b");
        assertEquals("'ensure'", ensure.getFilterText());
        assertEquals(new Range(new Position(3, 17), new Position(3, 21)), edit(ensure).getRange());
        assertTrue(items.stream().noneMatch(i -> i.getKind() == CompletionItemKind.Keyword), "no keywords inside quotes");
    }

    @Test
    void replacesAQuotedKeywordTheEditorClosedByItself() {
        CompletionItem ensure = item(complete(HEAD + "  Boolean r is P 'ens|'\n};"), "P 'ensure' b");
        assertEquals("'ensure'", ensure.getFilterText());
        assertEquals("'ensure' ${1:b}", edit(ensure).getNewText());
        assertEquals(new Range(new Position(3, 17), new Position(3, 22)), edit(ensure).getRange(),
            "the closing quote is replaced too");
    }

    @Test
    void completesRightAfterAnOpeningQuote() {
        CompletionItem ensure = item(complete(HEAD + "  Boolean r is P '|'\n};"), "P 'ensure' b");
        assertEquals(new Range(new Position(3, 17), new Position(3, 19)), edit(ensure).getRange());
    }

    @Test
    void replacesAWordBeingTyped() {
        CompletionItem during = item(complete(HEAD + "  Boolean r is dur|\n};"), "'during' b");
        assertEquals("during", during.getFilterText());
        assertEquals(new Range(new Position(3, 15), new Position(3, 18)), edit(during).getRange());
    }

    // ── Scopes ───────────────────────────────────────────────

    @Test
    void seesTheParametersInAnOperatorBodyButNotTheOperator() {
        List<String> labels = labels(complete(HEAD
            + "  Operator [ Boolean ] 'twice' Boolean x = |;\n};"));
        assertTrue(labels.contains("x"), labels::toString);
        assertFalse(labels.contains("'twice' x"), labels::toString);
    }

    @Test
    void proposesClassesWhereATypeIsWritten() {
        List<CompletionItem> items = complete("model M is {\n  class Pump is { Real v is external; };\n  |\n};");
        CompletionItem pump = item(items, "Pump");
        assertEquals(CompletionItemKind.Class, pump.getKind());
        assertTrue(labels(items).contains("Boolean"), "and the built-in types");
    }

    @Test
    void worksInAnIncompleteDocument() {
        List<String> labels = labels(complete(HEAD + "  Boolean broken is ;\n  Boolean r is |"));
        assertTrue(labels.contains("broken") && labels.contains("'during' b"), labels::toString);
    }

    @Test
    void fallsBackToTheLastDocumentThatHadADom() {
        String uri = "file:///test/Fallback.crml";
        try {
            ANALYZER.complete(uri, ParsedDocument.parse(HEAD + "  Boolean r is |\n};"), new Position(3, 15),
                CompletionEngine.ClientSupport.FULL, new HashMap<>());
            // No DOM at all: the definition kind is missing.
            String broken = "M is FORML union {\n  Boolean b is external;\n  Boolean r is \n};";
            List<CompletionItem> items = ANALYZER.complete(uri, ParsedDocument.parse(broken), new Position(2, 15),
                CompletionEngine.ClientSupport.FULL, new HashMap<>()).getItems();
            assertTrue(labels(items).contains("'during' b"), () -> labels(items).toString());
        } finally {
            ANALYZER.close(uri);
        }
    }

    @Test
    void proposesNothingInComments() {
        assertEquals(List.of(), complete(HEAD + "  // Boolean r is |\n};"));
    }

    // ── Members ──────────────────────────────────────────────

    private static final String PLANT = String.join("\n",
        "model Plant is ETL union {",
        "  class Valve is {",
        "    // Whether the valve lets the fluid through.",
        "    Boolean open is external;",
        "  };",
        "  class Pump is {",
        "    Boolean cav is external;",
        "    Valve inlet;",
        "    Real {} speeds is external;",
        "  };",
        "  class BigPump is {",
        "    Real temp is external;",
        "  } extends Pump;",
        "  Pump p1 is new Pump;",
        "  BigPump big is new BigPump;",
        "  Pump {} pumps is external;",
        "");

    @Test
    void proposesTheMembersOfAnObjectAfterItsDot() {
        List<CompletionItem> items = complete(PLANT + "  Boolean r is p1.|\n};");
        assertEquals(List.of("cav", "inlet", "speeds"), labels(items));
        CompletionItem inlet = item(items, "inlet");
        assertEquals(CompletionItemKind.Field, inlet.getKind());
        assertEquals("inlet", edit(inlet).getNewText());
        assertEquals(": Valve", inlet.getLabelDetails().getDetail());
        assertEquals(": Real {}", item(items, "speeds").getLabelDetails().getDetail());
    }

    @Test
    void followsThePathThroughTheClassesOfItsMembers() {
        Map<String, String> documentation = new HashMap<>();
        List<CompletionItem> items = complete(PLANT + "  Boolean r is p1.inlet.|\n};", CompletionEngine.ClientSupport.FULL, documentation);
        assertEquals(List.of("open"), labels(items));
        assertEquals("```crml\nBoolean open\n```\n\nMember of class Valve\n\nWhether the valve lets the fluid through.",
            documentation.get((String) item(items, "open").getData()));
    }

    @Test
    void proposesInheritedMembersAfterTheOwnOnes() {
        Map<String, String> documentation = new HashMap<>();
        List<CompletionItem> items = complete(PLANT + "  Boolean r is big.|\n};", CompletionEngine.ClientSupport.FULL, documentation);
        assertEquals(List.of("cav", "inlet", "speeds", "temp"), labels(items), "sorted by name");
        assertTrue(documentation.get((String) item(items, "cav").getData()).contains("Member of class Pump"));
        assertTrue(documentation.get((String) item(items, "temp").getData()).contains("Member of class BigPump"));
    }

    @Test
    void replacesTheMemberBeingTyped() {
        CompletionItem inlet = item(complete(PLANT + "  Boolean r is p1.inl|\n};"), "inlet");
        assertEquals(new Range(new Position(16, 18), new Position(16, 21)), edit(inlet).getRange());
        // And inside a complete expression.
        CompletionItem cav = item(complete(PLANT + "  Boolean r is p1.c| and true;\n};"), "cav");
        assertEquals(new Range(new Position(16, 18), new Position(16, 19)), edit(cav).getRange());
    }

    @Test
    void proposesElementOnlyAfterAPathThatIsASet() {
        List<String> set = labels(complete(PLANT + "  Boolean r is and pumps.|\n};"));
        assertEquals(List.of("cav", "inlet", "speeds", "element"), set);
        assertFalse(labels(complete(PLANT + "  Boolean r is p1.|\n};")).contains("element"));
        // A set member of one object makes the path a set too.
        assertTrue(labels(complete(PLANT + "  Real r is p1.speeds.|\n};")).contains("element"));
    }

    @Test
    void followsAClassThatRefersToItself() {
        String text = "model Chain is {\n  class Node is {\n    Boolean v is external;\n    Node next;\n  };\n"
            + "  Node n is new Node;\n  Boolean r is n.next.next.|\n};";
        // v first: it is a Boolean, as r is.
        assertEquals(List.of("v", "next"), labels(complete(text)));
    }

    @Test
    void proposesTheMembersOfAMemberInsideAClass() {
        String text = PLANT + "  class Station is {\n    Pump main;\n    Boolean ok is main.|\n  };\n};";
        assertEquals(List.of("cav", "inlet", "speeds"), labels(complete(text)));
    }

    @Test
    void proposesNoMemberWhereThePathCannotBeFollowed() {
        assertEquals(List.of("element"), labels(complete(PLANT + "  Boolean r is nothing.|\n};")));
        assertEquals(List.of("element"), labels(complete(PLANT + "  Boolean r is p1.cav.|\n};")), "cav is no object");
    }

    @Test
    void goesOnWithTheMembersOfAnObjectWhoseNameIsTyped() {
        Map<String, String> documentation = new HashMap<>();
        CompletionList list = list(PLANT + "  Boolean r is p1|\n};", CompletionEngine.ClientSupport.FULL, documentation);
        List<String> labels = labels(list.getItems());
        assertTrue(labels.containsAll(List.of("p1", "p1.cav", "p1.inlet", "p1.speeds")), labels::toString);
        assertTrue(labels.indexOf("p1") < labels.indexOf("p1.inlet"), labels::toString);
        CompletionItem inlet = item(list.getItems(), "p1.inlet");
        assertEquals("p1.inlet", edit(inlet).getNewText());
        assertEquals(new Range(new Position(16, 15), new Position(16, 17)), edit(inlet).getRange(), "replacing p1");
        assertEquals(CompletionItemKind.Field, inlet.getKind());
        assertEquals(": Valve", inlet.getLabelDetails().getDetail());
        assertTrue(documentation.get((String) inlet.getData()).contains("Member of class Pump"));
        assertFalse(labels.contains("p1.element"), "p1 is no set");
        assertFalse(labels.contains("big.cav"), "only for the name typed");
        assertFalse(list.isIncomplete());
    }

    @Test
    void goesOnWithTheMembersOfAMemberWhoseNameIsTyped() {
        List<String> labels = labels(complete(PLANT + "  Boolean r is p1.inlet|\n};"));
        // inlet.open first: it is a Boolean, as r is.
        assertEquals(List.of("inlet.open", "inlet"), labels.stream().filter(l -> l.startsWith("inlet")).collect(Collectors.toList()));
        // A member that is no object has nothing after it.
        assertFalse(labels(complete(PLANT + "  Boolean r is p1.cav|\n};")).stream().anyMatch(l -> l.startsWith("cav.")));
    }

    @Test
    void goesOnWithElementAfterASet() {
        List<String> labels = labels(complete(PLANT + "  Boolean r is and pumps|\n};"));
        assertTrue(labels.containsAll(List.of("pumps.cav", "pumps.element")), labels::toString);
    }

    @Test
    void asksAgainWhileTheNameOfAnObjectIsTyped() {
        CompletionEngine.ClientSupport full = CompletionEngine.ClientSupport.FULL;
        // p could become p1, then p1.inlet is proposed: the client must ask again.
        CompletionList start = list(PLANT + "  Boolean r is p|\n};", full, new HashMap<>());
        assertTrue(start.isIncomplete());
        assertFalse(labels(start.getItems()).contains("p1.inlet"));
        assertTrue(list(PLANT + "  Boolean r is |\n};", full, new HashMap<>()).isIncomplete());
        assertTrue(list(PLANT + "  Boolean r is p1.in|\n};", full, new HashMap<>()).isIncomplete());
        // No object starts so.
        assertFalse(list(PLANT + "  Boolean r is x|\n};", full, new HashMap<>()).isIncomplete());
        assertFalse(list(PLANT + "  Boolean r is p1.ca|\n};", full, new HashMap<>()).isIncomplete(), "cav is no object");
        assertFalse(list(HEAD + "  Boolean r is |\n};", full, new HashMap<>()).isIncomplete(), "no objects at all");
    }

    @Test
    void readsThePathBeforeTheDotFromTheTokens() {
        assertEquals(List.of("a", "b"), CompletionContext.pathBeforeDot("x is a . b /* c. */ ."));
        assertEquals(List.of(), CompletionContext.pathBeforeDot("x is S.element."));
        assertEquals(List.of(), CompletionContext.pathBeforeDot("x is (e)."));
        assertEquals(List.of(), CompletionContext.pathBeforeDot("x is 6."));
        assertEquals(List.of(), CompletionContext.pathBeforeDot("x is a.b"));
    }

    // ── What the grammar expects next ───────────────────────

    @Test
    void continuesAfterAWholeNameAtTheCursor() {
        List<CompletionItem> items = complete("model M is {\n  class MyClass|\n};");
        assertEquals(List.of("is", "="), labels(items), "the keyword before the grammar's token");
        TextEdit is = edit(item(items, "is"));
        assertEquals(" is", is.getNewText(), "after a space");
        assertEquals(new Range(new Position(1, 15), new Position(1, 15)), is.getRange(), "at the cursor, MyClass stays");
        assertEquals(" = ", edit(item(items, "=")).getNewText());
        assertEquals(List.of("is"), labels(complete("model M|")));
        assertTrue(labels(complete("model M is {\n  Boolean b|\n};")).containsAll(List.of("is", "=", ";")));
    }

    @Test
    void continuesAfterAWholeKeywordInsteadOfInsertingItAgain() {
        List<CompletionItem> items = complete("model M is {\n  class foo is|\n};");
        assertFalse(labels(items).contains("is"), labels(items)::toString);
        CompletionItem brace = item(items, "{");
        assertEquals(" {\n\t$0\n};", edit(brace).getNewText());
        assertEquals(new Range(new Position(1, 14), new Position(1, 14)), edit(brace).getRange());
        // A value that is a keyword: what continues it.
        List<String> afterTrue = labels(complete("model M is {\n  Boolean b is true|\n};"));
        assertTrue(afterTrue.containsAll(List.of(";", "and", "or")), afterTrue::toString);
        assertFalse(afterTrue.contains("true"), afterTrue::toString);
        // A word that is the start of others too still completes to them.
        List<String> in = labels(complete("model M is {\n  Boolean b is in|\n};"));
        assertTrue(in.contains("integrate … on …"), in::toString);
    }

    @Test
    void completesAWordThatCanStillGrowInstead() {
        // Boolean is whole, but it is what the word completes to: no continuation.
        List<String> labels = labels(complete("model M is {\n  Boolean|\n};"));
        assertTrue(labels.contains("Boolean"), labels::toString);
        assertFalse(labels.contains("{}"), labels::toString);
        // Nor where the word goes on after the cursor.
        assertEquals(List.of(), labels(complete("model M is {\n  class My|Class\n};")));
    }

    @Test
    void opensTheBodyOfAClassOrModel() {
        CompletionItem brace = item(complete("model M is {\n  class MyClass is |\n};"), "{");
        assertEquals("{\n\t$0\n};", edit(brace).getNewText());
        assertEquals(InsertTextFormat.Snippet, brace.getInsertTextFormat());
        assertEquals("{\n\t$0\n};", edit(item(complete("model M is ETL union |\n"), "{")).getNewText());
        CompletionEngine.ClientSupport plain = new CompletionEngine.ClientSupport(false, false, false);
        assertEquals("{", edit(item(complete("model M is {\n  class MyClass is |\n};", plain), "{")).getNewText());
    }

    @Test
    void endsAndClosesWhatIsOpen() {
        assertTrue(labels(complete("model M is {\n  Boolean b is true |\n};")).contains(";"));
        assertTrue(labels(complete("model M is {\n  Boolean b is true;\n}|")).contains(";"));
        assertTrue(labels(complete("model M is {\n  class C is {\n    Boolean b is external;\n  |\n};")).contains("}"));
        List<String> operator = labels(complete("library L is {\n  Operator [ Boolean |\n};"));
        assertTrue(operator.containsAll(List.of("]", "{}")), operator::toString);
        List<String> afterValue = labels(complete("model M is {\n  Boolean b is true |\n};"));
        assertEquals(";", afterValue.get(afterValue.size() - 1), "last: a token of the grammar");
    }

    @Test
    void goesOnWithTheRestOfAnOperatorAfterItsWord() {
        List<CompletionItem> items = complete(LIBRARY + "  Operator |\n};");
        assertEquals(List.of("[", "f is Operator"), labels(items));
        assertTemplate("[ " + CHOICE.apply(1) + " ] '${2:keyword}' " + CHOICE.apply(3) + " ${4:x} = ${5:value};$0",
            " … ] '…' … = …;", item(items, "["));
        assertTemplate("${1:f} is Operator [ " + CHOICE.apply(2) + " ] '${3:keyword}' " + CHOICE.apply(4)
            + " ${5:x} = ${6:value};$0", " [ … ] '…' … = …;", item(items, "f is Operator"));
        // Named already: the rest only.
        assertEquals(List.of("["), labels(complete(LIBRARY + "  Operator f is Operator |\n};")));
        // Without snippets, the bracket alone.
        CompletionEngine.ClientSupport plain = new CompletionEngine.ClientSupport(false, false, false);
        List<CompletionItem> bare = complete(LIBRARY + "  Operator |\n};", plain);
        assertEquals(List.of("["), labels(bare));
        assertEquals("[", edit(item(bare, "[")).getNewText());
        assertEquals(CompletionEngine.TRIGGER_SUGGEST, item(bare, "[").getCommand().getCommand(), "then the result type");
        // Right after the word, its templates complete it whole instead.
        assertTrue(labels(complete(LIBRARY + "  Operator|\n};")).containsAll(List.of("Operator", "Operator …")));
    }

    @Test
    void namesTheRootAfterTheFile() {
        CompletionItem name = item(complete("model |"), "Completion");
        assertTemplate("${1:Completion} is {\n\t$0\n};", " is { … };", name);
        assertEquals("Completion", edit(item(complete("library |",
            new CompletionEngine.ClientSupport(false, false, false)), "Completion")).getNewText());
        assertEquals(List.of(), labels(complete("model M is {\n  class |\n};")), "only the root is named so");
    }

    @Test
    void opensTheParenthesesOfACategoryPair() {
        assertEquals(List.of("("), labels(complete("model M is {\n  Category k = { |\n};")));
    }

    @Test
    void offersTheEmptySetAfterAType() {
        CompletionItem set = item(complete("model M is {\n  Real |\n};"), "{}");
        assertEquals("{}", edit(set).getNewText());
    }

    @Test
    void offersNoBracketWhereAValueStarts() {
        List<String> labels = labels(complete("model M is {\n  Boolean b is |\n};"));
        assertFalse(labels.contains("{") || labels.contains("(") || labels.contains(";"), labels::toString);
    }

    // ── Declaration headers ──────────────────────────────────

    private static final String LIBRARY = "library L is {\n  class Valve is {\n    Boolean open is external;\n  };\n";

    @Test
    void continuesAnOperatorHeaderWithEqualsAKeywordOrAParameter() {
        List<CompletionItem> items = complete(LIBRARY + "  Operator [ Boolean ] 'during' Boolean b |\n};");
        List<String> labels = labels(items);
        // The types, which insert a parameter, first; the grammar's tokens last.
        assertEquals(List.of("Valve", "Boolean"), labels.subList(0, 2), labels::toString);
        assertEquals(List.of("'keyword'", "="), labels.subList(labels.size() - 2, labels.size()), labels::toString);
        assertTrue(labels.contains("Periods"), labels::toString);

        CompletionItem equals = item(items, "=");
        assertEquals("= ", edit(equals).getNewText());
        assertEquals(CompletionEngine.TRIGGER_SUGGEST, equals.getCommand().getCommand(), "then the value is completed");
        CompletionItem keyword = item(items, "'keyword'");
        assertEquals("'${1:keyword}'", edit(keyword).getNewText());
        assertEquals(InsertTextFormat.Snippet, keyword.getInsertTextFormat());
        assertEquals("'", keyword.getFilterText());
        // A type starts a parameter, of a built-in type or a class in scope.
        assertEquals("Boolean ${1:name}", edit(item(items, "Boolean")).getNewText());
        assertEquals("Valve ${1:name}", edit(item(items, "Valve")).getNewText());
    }

    @Test
    void offersEqualsOnlyOnceTheHeaderHasAParameterOrKeyword() {
        List<String> afterKeyword = labels(complete(LIBRARY + "  Operator [ Clock ] Boolean b 'becomes true' |\n};"));
        assertTrue(afterKeyword.containsAll(List.of("=", "'keyword'", "Boolean")), afterKeyword::toString);
        List<String> empty = labels(complete(LIBRARY + "  Operator [ Boolean ] |\n};"));
        assertTrue(empty.containsAll(List.of("'keyword'", "Boolean")), empty::toString);
        assertFalse(empty.contains("="), empty::toString);
    }

    @Test
    void offersNothingNewWhereTheHeaderNeedsANameOrTheResultType() {
        // The name of a parameter: anything.
        List<String> name = labels(complete(LIBRARY + "  Operator [ Boolean ] 'during' Boolean |\n};"));
        assertFalse(name.contains("=") || name.contains("'keyword'"), name::toString);
        // The result type: a type alone, not a parameter.
        List<CompletionItem> result = complete(LIBRARY + "  Operator [ |\n};");
        assertFalse(labels(result).contains("'keyword'"), labels(result)::toString);
        assertEquals("Boolean", edit(item(result, "Boolean")).getNewText());
    }

    @Test
    void continuesATemplateHeaderWithAKeywordThenEquals() {
        List<String> start = labels(complete(LIBRARY + "  Template |\n};"));
        assertTrue(start.contains("'keyword'"), start::toString);
        assertFalse(start.contains("="), start::toString);
        List<String> after = labels(complete(LIBRARY + "  Template b1 'implies' |\n};"));
        assertTrue(after.containsAll(List.of("'keyword'", "=")), after::toString);
    }

    @Test
    void offersEqualsAfterTheParametersOfAProgramStyleOperator() {
        List<String> labels = labels(complete(LIBRARY + "  Operator f is Operator [ Boolean ] (Boolean a) |\n};"));
        assertEquals(List.of("="), labels);
    }

    @Test
    void offersEqualsWithIsWhereAVariableIsDefined() {
        List<String> labels = labels(complete("model M is {\n  Boolean b |\n};"));
        assertTrue(labels.containsAll(List.of("=", "is")), labels::toString);
        assertFalse(labels.contains("'keyword'"), labels::toString);
    }

    @Test
    void offersNoNewKeywordInsideAnExpression() {
        List<String> labels = labels(complete(HEAD + "  Boolean r is |\n};"));
        assertFalse(labels.contains("'keyword'") || labels.contains("="), labels::toString);
        labels = labels(complete(HEAD + "  Operator [ Boolean ] 'twice' Boolean x = |;\n};"));
        assertFalse(labels.contains("'keyword'") || labels.contains("="), labels::toString);
    }

    @Test
    void insertsPlainHeaderItemsForClientsWithoutSnippets() {
        List<CompletionItem> items = complete(LIBRARY + "  Operator [ Boolean ] 'during' Boolean b |\n};",
            new CompletionEngine.ClientSupport(false, false, false));
        assertEquals("'keyword'", edit(item(items, "'keyword'")).getNewText());
        assertEquals("Boolean", edit(item(items, "Boolean")).getNewText(), "no parameter template");
    }

    // ── Dependencies ─────────────────────────────────────────

    @Test
    void proposesTheLibrariesToDependOn() {
        List<CompletionItem> items = complete("model M is |");
        CompletionItem etl = item(items, "ETL");
        assertEquals("ETL union ", edit(etl).getNewText());
        assertEquals(CompletionItemKind.Module, etl.getKind());
        assertEquals("library", etl.getLabelDetails().getDescription());
        assertTrue(labels(items).contains("FORML"), () -> labels(items).toString());
    }

    @Test
    void leavesOutTheDependenciesAlreadyListed() {
        List<String> labels = labels(complete("model M is ETL union |\n{\n};"));
        assertTrue(labels.contains("FORML"), labels::toString);
        assertFalse(labels.contains("ETL"), labels::toString);
    }

    @Test
    void proposesNamesInAFlattenedSet() {
        CompletionItem forml = item(complete("model M is flatten { ETL, |"), "FORML");
        assertEquals("FORML", edit(forml).getNewText(), "the union comes after the set");
    }

    @Test
    void proposesOpenModelsToModelsOnly() {
        String other = "file:///test/Other.crml";
        try {
            ANALYZER.diagnose(other, ParsedDocument.parse("model Other is {\n  Boolean o is true;\n};"));
            assertTrue(labels(complete("model M is |")).contains("Other"));
            assertFalse(labels(complete("library L is |")).contains("Other"), "a library cannot depend on a model");
        } finally {
            ANALYZER.close(other);
        }
    }

    // ── Templates ────────────────────────────────────────────

    @Test
    void startsAModelOrLibraryNamedAfterTheFile() {
        List<CompletionItem> items = complete("|");
        assertTemplate("model ${1:Completion} is {\n\t$0\n};", " … is { … };", item(items, "model"));
        assertTemplate("library ${1:Completion} is {\n\t$0\n};", " … is { … };", item(items, "library"));
        assertEquals("package", edit(item(items, "package")).getNewText(), "no template for package");
        // Replacing what is typed.
        TextEdit model = edit(item(complete("mod|"), "model"));
        assertEquals(new Range(new Position(0, 0), new Position(0, 3)), model.getRange());
    }

    @Test
    void declaresAVariableOfTheTypeChosen() {
        List<CompletionItem> items = complete("model M is {\n  |\n};");
        assertTemplate("Boolean ${1:name} is ${2:value};$0", " … is …;", item(items, "Boolean"));
        assertTemplate("Real ${1:name} is ${2:value};$0", " … is …;", item(items, "Real"));
        assertEquals("Boolean name is value;", item(items, "Boolean").getDetail());
        assertEquals(CompletionItemKind.Class, item(items, "Boolean").getKind(), "still chosen as a type");
    }

    @Test
    void declaresAnObjectOfAClassWithItsConstructor() {
        CompletionItem pump = item(complete("model M is {\n  class Pump is { Real v is external; };\n  |\n};"), "Pump");
        assertTemplate("Pump ${1:name} is ${2:new Pump};$0", " … is …;", pump);
        assertEquals(CompletionItemKind.Class, pump.getKind());
    }

    @Test
    void startsAClass() {
        assertTemplate("class ${1:Name} is {\n\t$0\n};", " … is { … };", item(complete("model M is {\n  |\n};"), "class"));
    }

    /** The tab stop of an operator's type: the built-in types, Boolean last. */
    private static final java.util.function.IntFunction<String> CHOICE =
        stop -> "${" + stop + "|Real,Integer,Clock,Event,Period,Periods,Requirement,String,Boolean|}";

    @Test
    void declaresAnOperatorUnnamedOrNamed() {
        List<CompletionItem> items = complete(LIBRARY + "  |\n};");
        CompletionItem unnamed = item(items, "Operator");
        assertTemplate("Operator [ " + CHOICE.apply(1) + " ] '${2:keyword}' " + CHOICE.apply(3) + " ${4:x} = ${5:value};$0",
            " [ … ] '…' … = …;", unnamed);
        assertEquals("Operator [ Real ] 'keyword' Real x = value;", unnamed.getDetail());
        CompletionItem named = item(items, "Operator …");
        assertTemplate("Operator ${1:f} is Operator [ " + CHOICE.apply(2) + " ] '${3:keyword}' " + CHOICE.apply(4)
                + " ${5:x} = ${6:value};$0",
            " is Operator [ … ] '…' … = …;", named);
        assertEquals("Operator", named.getFilterText());
        assertEquals("Operator f is Operator [ Real ] 'keyword' Real x = value;", named.getDetail());
        List<String> labels = labels(items);
        assertEquals(labels.indexOf("Operator") + 1, labels.indexOf("Operator …"), labels::toString);
        // Models declare operators too.
        assertTrue(labels(complete("model M is {\n  |\n};")).contains("Operator …"));
    }

    @Test
    void completesANamedOperatorAfterItsName() {
        for (String header : List.of("Operator f is ", "Operator f is new ")) {
            List<CompletionItem> items = complete(LIBRARY + "  " + header + "|\n};");
            assertTemplate("Operator [ " + CHOICE.apply(1) + " ] '${2:keyword}' " + CHOICE.apply(3) + " ${4:x} = ${5:value};$0",
                " [ … ] '…' … = …;", item(items, "Operator"));
            assertFalse(labels(items).contains("Operator …"), "named already");
        }
    }

    @Test
    void declaresATemplate() {
        CompletionItem template = item(complete(LIBRARY + "  |\n};"), "Template");
        assertTemplate("Template '${1:keyword}' ${2:x} = ${3:value};$0", " '…' … = …;", template);
        assertEquals("Template 'keyword' x = value;", template.getDetail());
    }

    @Test
    void insertsOperatorsAndTemplatesThatParse() {
        String[][] cases = {
            {LIBRARY + "  ", "Operator"}, {LIBRARY + "  ", "Operator …"}, {LIBRARY + "  ", "Template"},
            {LIBRARY + "  Operator f is ", "Operator"}, {LIBRARY + "  Operator f is new ", "Operator"},
        };
        for (String[] c : cases) {
            String inserted = edit(item(complete(c[0] + "|\n};"), c[1])).getNewText()
                .replaceAll("\\$\\{\\d+:([^}]*)\\}", "$1").replaceAll("\\$\\{\\d+\\|([^,|]*)[^}]*\\}", "$1")
                .replace("$0", "");
            String text = c[0] + inserted + "\n};";
            assertEquals(List.of(), ParsedDocument.parse(text).errors, text);
        }
        // Each type offered, as the result and the parameter.
        for (String type : CompletionEngine.OPERATOR_TYPES) {
            String text = LIBRARY + "  Operator [ " + type + " ] 'keyword' " + type + " x = value;\n};";
            assertEquals(List.of(), ParsedDocument.parse(text).errors, text);
        }
    }

    @Test
    void insertsOperatorAndTemplateKeywordsWhereTheLineGoesOnOrWithoutSnippets() {
        assertEquals("Operator", edit(item(complete(LIBRARY + "  | [ Boolean ] 'p' Boolean b = b;\n};"), "Operator")).getNewText());
        List<CompletionItem> plain = complete(LIBRARY + "  |\n};", new CompletionEngine.ClientSupport(false, false, false));
        assertEquals("Operator", edit(item(plain, "Operator")).getNewText());
        assertEquals("Template", edit(item(plain, "Template")).getNewText());
        assertFalse(labels(plain).contains("Operator …"), labels(plain)::toString);
    }

    @Test
    void declaresVariablesInClassesAndAfterConstantToo() {
        assertTemplate("Boolean ${1:name} is ${2:value};$0", " … is …;",
            item(complete("model M is {\n  class Pump is {\n    |\n  };\n};"), "Boolean"));
        assertTemplate("Boolean ${1:name} is ${2:value};$0", " … is …;",
            item(complete("model M is {\n  constant |\n};"), "Boolean"));
    }

    @Test
    void insertsOnlyTheTypeWhereNoDeclarationStarts() {
        // The type of an operator: a built-in type, a class.
        List<CompletionItem> items = complete("library L is {\n  class Pump is { Real v is external; };\n  Operator [ |");
        assertEquals("Boolean", edit(item(items, "Boolean")).getNewText());
        assertFalse(InsertTextFormat.Snippet.equals(item(items, "Boolean").getInsertTextFormat()));
        assertEquals("Pump", edit(item(items, "Pump")).getNewText());
    }

    @Test
    void insertsOnlyTheWordWhenTheLineGoesOn() {
        assertEquals("Boolean", edit(item(complete("model M is {\n  Boo| b is external;\n};"), "Boolean")).getNewText());
        assertEquals("class", edit(item(complete("model M is {\n  | Pump is {};\n};"), "class")).getNewText());
    }

    @Test
    void insertsTheWordForClientsWithoutSnippets() {
        CompletionEngine.ClientSupport plain = new CompletionEngine.ClientSupport(false, false, false);
        assertEquals("Boolean", edit(item(complete("model M is {\n  |\n};", plain), "Boolean")).getNewText());
        assertEquals("model", edit(item(complete("|", plain), "model")).getNewText());
    }

    @Test
    void namesTheRootAfterTheFileIfItCan() {
        assertEquals("Speed", Analyzer.rootName("file:///work/Speed.crml"));
        assertEquals(null, Analyzer.rootName("file:///work/My%20Speed.crml"));
        assertEquals(null, Analyzer.rootName("untitled:Untitled-1"));
        assertEquals("library ${1:Name} is {\n\t$0\n};",
            edit(item(CompletionEngine.complete(ParsedDocument.parse(""), new Position(0, 0), ScopeSnapshot.EMPTY,
                List.of(), CompletionEngine.ClientSupport.FULL, new HashMap<>(), null).getItems(), "library")).getNewText());
    }

    private static void assertTemplate(String snippet, String shape, CompletionItem item) {
        assertEquals(snippet, edit(item).getNewText());
        assertEquals(InsertTextFormat.Snippet, item.getInsertTextFormat());
        assertEquals(shape, item.getLabelDetails().getDetail());
    }

    // ── Client support and documentation ────────────────────

    @Test
    void insertsPlainTextForClientsWithoutSnippets() {
        List<CompletionItem> items = complete(HEAD + "  Boolean r is |\n};", new CompletionEngine.ClientSupport(false, false, false));
        CompletionItem ensure = item(items, "P 'ensure' b");
        assertEquals("P 'ensure' b", edit(ensure).getNewText());
        assertEquals(InsertTextFormat.PlainText, ensure.getInsertTextFormat());
        assertEquals("Boolean · FORML", ensure.getDetail());
    }

    @Test
    void documentsAnOperatorWithItsSignatureCommentAndLibrary() {
        Map<String, String> documentation = new HashMap<>();
        List<CompletionItem> items = complete(HEAD + "  Boolean r is |\n};", CompletionEngine.ClientSupport.FULL, documentation);
        CompletionItem becomesTrue = item(items, "b 'becomes true'");
        assertEquals(": Clock", becomesTrue.getLabelDetails().getDetail());
        assertEquals("ETL", becomesTrue.getLabelDetails().getDescription());
        String markdown = documentation.get((String) becomesTrue.getData());
        assertNotNull(markdown);
        assertEquals("```crml\nOperator [ Clock ] Boolean b 'becomes true'\n```\n\n"
            + "Operators on events\nEvents generated when a Boolean becomes true\n\nFrom ETL", markdown);
    }

    // ─────────────────────────────────────────────────────────

    static List<CompletionItem> complete(String textWithCursor) {
        return complete(textWithCursor, CompletionEngine.ClientSupport.FULL);
    }

    static List<CompletionItem> complete(String textWithCursor, CompletionEngine.ClientSupport support) {
        return complete(textWithCursor, support, new HashMap<>());
    }

    static List<CompletionItem> complete(String textWithCursor, CompletionEngine.ClientSupport support,
                                         Map<String, String> documentation) {
        return list(textWithCursor, support, documentation).getItems();
    }

    static CompletionList list(String textWithCursor, CompletionEngine.ClientSupport support,
                               Map<String, String> documentation) {
        int cursor = textWithCursor.indexOf('|');
        String text = textWithCursor.substring(0, cursor) + textWithCursor.substring(cursor + 1);
        ParsedDocument document = ParsedDocument.parse(text);
        try {
            return ANALYZER.complete(URI, document, document.positions.positionOfOffset(cursor), support, documentation);
        } finally {
            ANALYZER.close(URI);
        }
    }

    /** The labels in the order the client lists them. */
    static List<String> labels(List<CompletionItem> items) {
        List<CompletionItem> sorted = new ArrayList<>(items);
        sorted.sort(Comparator.comparing(i -> i.getSortText() == null ? i.getLabel() : i.getSortText()));
        return sorted.stream().map(CompletionItem::getLabel).collect(Collectors.toList());
    }

    static CompletionItem item(List<CompletionItem> items, String label) {
        return items.stream().filter(i -> i.getLabel().equals(label)).findFirst()
            .orElseThrow(() -> new AssertionError("no item " + label + " in " + labels(items)));
    }

    static TextEdit edit(CompletionItem item) {
        return item.getTextEdit().getLeft();
    }
}
