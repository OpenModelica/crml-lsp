package org.openmodelica.crml.lsp.document;

import org.antlr.v4.runtime.Token;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.lsp4j.Range;
import org.openmodelica.crml.language.workspace.SourceMap;
import org.openmodelica.crml.model.metamodel.NamedEntity;

/** Where objects of the object model of a document are in its text. */
public final class SourceRanges {
    private SourceRanges() {
    }

    /** The text from the start of one token to the end of another; null if either is missing. */
    public static Range range(ParsedDocument document, Token start, Token stop) {
        if (start == null || stop == null) return null;
        return document.positions.range(start.getStartIndex(), stop.getStopIndex() + 1);
    }

    /** All of the text an object was built from; null if it was not traced. */
    public static Range of(ParsedDocument document, SourceMap map, EObject object) {
        return range(document, map.start(object), map.stop(object));
    }

    /**
     * The first token of a declaration that is its name, e.g. M in
     * {@code model M is}, Speed in {@code type Speed is …}; null if it has no
     * name or none of its tokens is it.
     */
    public static Token nameToken(ParsedDocument document, SourceMap map, NamedEntity entity) {
        Token start = map.start(entity);
        Token stop = map.stop(entity);
        if (entity.getName() == null || start == null || stop == null) return null;
        for (Token token : document.tokens) {
            if (token.getTokenIndex() < start.getTokenIndex()) continue;
            if (token.getTokenIndex() > stop.getTokenIndex()) break;
            if (token.getChannel() == Token.DEFAULT_CHANNEL && entity.getName().equals(token.getText())) return token;
        }
        return null;
    }
}
