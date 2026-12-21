package org.openmodelica.crml.lsp.features.completion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.stream.Collectors;

import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.Test;
import org.openmodelica.crml.lsp.document.ParsedDocument;

/** Completion from the grammar alone, for when the analysis fails. */
class KeywordCompletionTest {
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
}
