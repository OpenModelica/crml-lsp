package org.openmodelica.crml.lsp.features.definition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

import org.antlr.v4.runtime.Token;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.lsp4j.LocationLink;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.openmodelica.crml.language.workspace.CrmlResource;
import org.openmodelica.crml.language.workspace.CrmlWorkspace;
import org.openmodelica.crml.language.workspace.RootHeader;
import org.openmodelica.crml.language.workspace.SourceMap;
import org.openmodelica.crml.lsp.document.ParsedDocument;
import org.openmodelica.crml.lsp.document.SourceRanges;
import org.openmodelica.crml.model.metamodel.ComputedValue;
import org.openmodelica.crml.model.metamodel.NamedEntity;

/**
 * Where what is named at a position is declared, from the object model of an
 * analysed document:
 * <ul>
 * <li>a name the front end resolved: a variable, each segment of a path
 *     ({@code p1.inlet.open}), a type or class, the type a type is based on,
 *     a superclass, a member bound by a constructor ({@code cav} in
 *     {@code new Pump (cav is false)});</li>
 * <li>a keyword of a call of a user operator or template: the operator;</li>
 * <li>a dependency in the header ({@code ETL} in {@code model M is ETL union}):
 *     the library or model;</li>
 * <li>the name of a declaration: the declaration itself.</li>
 * </ul>
 * The declaration may be in another open document or in a bundled library.
 * Built-in types and operators have no declaration in a file: nothing is
 * found for them.
 */
public final class Definitions {
    private Definitions() {
    }

    /**
     * The declarations of what is named at {@code position}; empty if none.
     *
     * @param textOf the text a resource of the workspace was loaded from; null if unknown
     */
    public static List<LocationLink> at(CrmlResource resource, ParsedDocument document, Position position,
                                 CrmlWorkspace workspace, Function<CrmlResource, String> textOf) {
        int index = document.positions.codePointIndex(document.positions.offset(position));
        Token token = tokenAt(document, index);
        if (token == null) return Collections.emptyList();
        Range origin = SourceRanges.range(document, token, token);

        EObject dependency = dependency(resource, workspace, token);
        if (dependency != null) return link(origin, dependency, textOf);

        SourceMap map = resource.getSourceMap();
        if (resource.getRoot() == null || map == null) return Collections.emptyList();
        EObject at = map.objectAt(index);
        return at == null ? Collections.emptyList() : link(origin, declaration(map, document, at, token), textOf);
    }

    /** The word, symbol or quoted keyword at a code point index; null between tokens and in comments. */
    private static Token tokenAt(ParsedDocument document, int index) {
        for (Token token : document.tokens) {
            if (token.getStartIndex() <= index && index <= token.getStopIndex()) {
                return token.getChannel() == Token.DEFAULT_CHANNEL ? token : null;
            }
        }
        return null;
    }

    /** The root a dependency of the header names, if the token is one; null otherwise. */
    private static EObject dependency(CrmlResource resource, CrmlWorkspace workspace, Token token) {
        RootHeader header = resource.getHeader();
        if (header == null) return null;
        for (RootHeader.DependencyName dependency : header.dependencies()) {
            if (dependency.line() == token.getLine() && dependency.column() == token.getCharPositionInLine()) {
                List<CrmlResource> declaring = workspace.getIndex().lookup(dependency.name()).resources();
                return declaring.isEmpty() ? null : declaring.get(0).getRoot();
            }
        }
        return null;
    }

    /**
     * What the token names, from the innermost object at it: the target of
     * one of its references written with the token, or of one of an object
     * built with it but not traced on its own (e.g. the type of a
     * constructor); the operator of a call; the object itself at its name.
     */
    private static EObject declaration(SourceMap map, ParsedDocument document, EObject at, Token token) {
        for (EObject host : untracedWith(map, at)) {
            EObject target = referenced(map, host, token.getText());
            if (target != null) return target;
        }
        if (at instanceof ComputedValue) {
            // The innermost object at a keyword of the call, not at an operand.
            return ((ComputedValue) at).getOperator();
        }
        if (at instanceof NamedEntity) {
            Token name = SourceRanges.nameToken(document, map, (NamedEntity) at);
            if (name != null && name.getTokenIndex() == token.getTokenIndex()) return at;
        }
        return null;
    }

    /** The object and those it contains that have no source of their own, which it was built with. */
    private static List<EObject> untracedWith(SourceMap map, EObject object) {
        List<EObject> objects = new ArrayList<>();
        objects.add(object);
        for (int i = 0; i < objects.size(); i++) {
            for (EObject content : objects.get(i).eContents()) {
                if (map.node(content) == null) objects.add(content);
            }
        }
        return objects;
    }

    /** The target of the reference of {@code host} written with {@code name}; null if none is. */
    private static EObject referenced(SourceMap map, EObject host, String name) {
        for (SourceMap.Link link : map.links(host)) {
            if (!name.equals(link.name())) continue;
            EStructuralFeature feature = link.feature();
            Object value = host.eGet(feature);
            if (value instanceof List) {
                // As many names as targets, in source order.
                List<?> targets = (List<?>) value;
                int position = map.names(host, feature).indexOf(name);
                value = position >= 0 && position < targets.size() ? targets.get(position) : null;
            }
            if (value instanceof EObject) return (EObject) value;
        }
        return null;
    }

    /**
     * A link from the origin to the declaration: all of it, its name
     * selected; none if it is not in a file of the workspace (e.g. a
     * built-in) or not resolved.
     */
    private static List<LocationLink> link(Range origin, EObject declaration, Function<CrmlResource, String> textOf) {
        if (declaration == null || declaration.eIsProxy() || !(declaration.eResource() instanceof CrmlResource)) {
            return Collections.emptyList();
        }
        CrmlResource resource = (CrmlResource) declaration.eResource();
        SourceMap map = resource.getSourceMap();
        String text = textOf.apply(resource);
        if (map == null || text == null) return Collections.emptyList();
        // The tokens of the text again, for positions in it; the same text gives the same token indices.
        ParsedDocument document = ParsedDocument.parse(text);
        Range whole = SourceRanges.of(document, map, declaration);
        if (whole == null) return Collections.emptyList();
        Token name = declaration instanceof NamedEntity
            ? SourceRanges.nameToken(document, map, (NamedEntity) declaration) : null;
        Range selection = name == null ? whole : SourceRanges.range(document, name, name);
        return List.of(new LocationLink(resource.getURI().toString(), whole, selection, origin));
    }
}
