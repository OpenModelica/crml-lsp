package org.openmodelica.crml.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.stream.Collectors;

import org.eclipse.lsp4j.CompletionContext;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionParams;
import org.eclipse.lsp4j.CompletionTriggerKind;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.junit.jupiter.api.Test;

/** Typing the dot of a path asks for its members, and only there. */
class MemberTriggerTest {
    private static final String URI = "file:///test/Trigger.crml";
    private static final String TEXT = String.join("\n",
        "model Trigger is {",
        "  class Pump is {",
        "    Boolean cav is external;",
        "  };",
        "  Pump p1 is new Pump;",
        "  Boolean r is p1.",
        "  Real x is 6.",
        "};");

    @Test
    void proposesTheMembersAfterTheDotOfAPathOnly() throws Exception {
        CrmlTextDocumentService service = new CrmlTextDocumentService();
        service.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(URI, "crml", 1, TEXT)));
        assertEquals(List.of("cav"), byDot(service, new Position(5, 18)));
        assertEquals(List.of(), byDot(service, new Position(6, 14)), "the dot of a number");
    }

    private static List<String> byDot(CrmlTextDocumentService service, Position position) throws Exception {
        CompletionParams params = new CompletionParams(new TextDocumentIdentifier(URI), position,
            new CompletionContext(CompletionTriggerKind.TriggerCharacter, "."));
        return service.completion(params).get().getRight().getItems().stream()
            .map(CompletionItem::getLabel).collect(Collectors.toList());
    }
}
