package org.openmodelica.crml.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.eclipse.lsp4j.CodeLens;
import org.eclipse.lsp4j.CodeLensParams;
import org.eclipse.lsp4j.DidOpenTextDocumentParams;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.TextDocumentIdentifier;
import org.eclipse.lsp4j.TextDocumentItem;
import org.junit.jupiter.api.Test;

/** The code lens above a model that translates it. */
class CodeLensTest {
    private static final String URI = "file:///test/Speed.crml";

    @Test
    void offersTheTranslationAboveModelsOnly() throws Exception {
        CrmlTextDocumentService service = new CrmlTextDocumentService();
        service.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(URI, "crml", 1, Samples.SPEED)));
        List<? extends CodeLens> lenses = service.codeLens(new CodeLensParams(new TextDocumentIdentifier(URI))).get();
        assertEquals(1, lenses.size());
        assertEquals(new Range(new Position(0, 6), new Position(0, 11)), lenses.get(0).getRange());
        assertEquals(CrmlTextDocumentService.TRANSLATE_COMMAND, lenses.get(0).getCommand().getCommand());
        assertEquals(List.of(URI), lenses.get(0).getCommand().getArguments());

        String library = "file:///test/L.crml";
        service.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(library, "crml", 1, "library L is {\n};")));
        assertEquals(List.of(), service.codeLens(new CodeLensParams(new TextDocumentIdentifier(library))).get());
    }
}
