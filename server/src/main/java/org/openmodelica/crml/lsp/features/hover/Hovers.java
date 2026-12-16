package org.openmodelica.crml.lsp.features.hover;

import java.util.Map;

import org.antlr.v4.runtime.Token;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.MarkupContent;
import org.eclipse.lsp4j.MarkupKind;
import org.eclipse.lsp4j.Position;
import org.openmodelica.crml.language.scope.BuiltIns;
import org.openmodelica.crml.language.workspace.CrmlResource;
import org.openmodelica.crml.language.workspace.RootHeader;
import org.openmodelica.crml.language.workspace.SourceMap;
import org.openmodelica.crml.lsp.document.ParsedDocument;
import org.openmodelica.crml.lsp.document.SourceRanges;
import org.openmodelica.crml.lsp.scope.ScopeSnapshot;
import org.openmodelica.crml.model.base.typing.ValueType;
import org.openmodelica.crml.model.metamodel.BuiltinType;
import org.openmodelica.crml.model.metamodel.ComputedValue;
import org.openmodelica.crml.model.metamodel.CustomOperator;
import org.openmodelica.crml.model.metamodel.MemberSegment;
import org.openmodelica.crml.model.metamodel.NamedEntity;
import org.openmodelica.crml.model.metamodel.PathElement;
import org.openmodelica.crml.model.metamodel.Sequence;
import org.openmodelica.crml.model.metamodel.Type;
import org.openmodelica.crml.model.metamodel.TypeParameter;
import org.openmodelica.crml.model.metamodel.TypeReference;
import org.openmodelica.crml.model.metamodel.Value;
import org.openmodelica.crml.model.metamodel.Variable;
import org.openmodelica.crml.model.metamodel.VariableReference;

/**
 * What hovering shows, from the object model of an analysed document:
 * <ul>
 * <li>a variable, or a reference to one: its declared type and documentation;
 * <li>a call to a user operator or template, or its declaration: the
 *     operator's signature and documentation, and the type of the call if
 *     lifting makes it a set;
 * <li>another expression: the type the front end infers for it;
 * <li>a path ({@code p1.inlet.open}): each segment on its own, the first
 *     as a variable, the others as the member of their class;
 * <li>a type declaration or one of its parameters: as written, with its
 *     documentation;
 * <li>a class or the model or library itself: its name and documentation,
 *     only at its name.
 * </ul>
 * The innermost object at the position that has something to show is
 * described, and the range is the part of the text it describes; nothing is
 * shown between tokens or in comments.
 */
public final class Hovers {
    private Hovers() {
    }

    /** What to show at {@code position}; null if nothing. */
    public static Hover at(CrmlResource resource, ParsedDocument document, Position position, boolean markdown) {
        EObject root = resource.getRoot();
        SourceMap map = resource.getSourceMap();
        if (root == null || map == null) return null;
        int index = document.positions.codePointIndex(document.positions.offset(position));
        if (!onToken(document, index)) return null;
        for (EObject object = map.objectAt(index); object != null; object = object.eContainer()) {
            if (object instanceof MemberSegment) {
                // .inlet in p1.inlet.open: only that segment.
                String text = segment((MemberSegment) object, root);
                return text == null ? null : hover(text, markdown, document, map.start(object), map.stop(object));
            }
            if (object instanceof VariableReference && ((VariableReference) object).getNext() != null) {
                // The first segment of a path: the variable, at its name only. The
                // members are segments of their own; the dots between them show nothing.
                Token first = map.start(object);
                if (!covers(first, index)) return null;
                String text = describe(object, resource, document);
                return text == null ? null : hover(text, markdown, document, first, first);
            }
            if (object == root || object instanceof org.openmodelica.crml.model.metamodel.Class) {
                // They span many lines: shown at their name only, and only it is highlighted.
                Token name = SourceRanges.nameToken(document, map, (NamedEntity) object);
                if (!covers(name, index)) return null;
                String text = describe(object, resource, document);
                return text == null ? null : hover(text, markdown, document, name, name);
            }
            String text = describe(object, resource, document);
            if (text == null) continue;
            return hover(text, markdown, document, map.start(object), map.stop(object));
        }
        return null;
    }

    private static Hover hover(String text, boolean markdown, ParsedDocument document, Token start, Token stop) {
        return new Hover(content(text, markdown), SourceRanges.range(document, start, stop));
    }

    private static boolean covers(Token token, int index) {
        return token != null && token.getStartIndex() <= index && index <= token.getStopIndex();
    }

    /** True if a token that is not a comment or whitespace covers the code point index. */
    private static boolean onToken(ParsedDocument document, int index) {
        for (Token token : document.tokens) {
            if (token.getStartIndex() <= index && index <= token.getStopIndex()) {
                return token.getChannel() == Token.DEFAULT_CHANNEL;
            }
        }
        return false;
    }

    /** The Markdown for an object; null if it has nothing to show. */
    static String describe(EObject object, CrmlResource resource, ParsedDocument document) {
        EObject root = resource.getRoot();
        if (object instanceof VariableReference) {
            Variable variable = ((VariableReference) object).getVariable();
            return variable == null || variable.eIsProxy() ? null : variable(variable, root);
        }
        if (object instanceof Variable) return variable((Variable) object, root);
        if (object instanceof ComputedValue) {
            CustomOperator operator = ((ComputedValue) object).getOperator();
            if (operator == null || operator.eIsProxy()) return null;
            String text = operator(operator, root);
            // An operator returns a single value: a set means the call is
            // lifted, applying the operator to each element.
            String call = typeName(((ComputedValue) object).getInferredType());
            if (call != null && call.endsWith("{}")) text += "\n\nThis call is a set: `" + call + "`";
            return text;
        }
        if (object instanceof CustomOperator) return operator((CustomOperator) object, root);
        if (object instanceof Sequence || object instanceof TypeReference) {
            // An unresolved call (reported as such), or the type of a declaration.
            return null;
        }
        if (object instanceof Value) {
            String type = typeName(((Value) object).getInferredType());
            return type == null ? null : code(type) + "\n\nType of the expression";
        }
        if (object == root) {
            RootHeader header = resource.getHeader();
            String kind = header == null ? null : header.kind();
            return named((NamedEntity) root, kind == null ? "" : kind + " ", root);
        }
        if (object instanceof org.openmodelica.crml.model.metamodel.Class) {
            return named((NamedEntity) object, "class ", root);
        }
        if (object instanceof Type) {
            String declaration = asWritten(document, resource.getSourceMap(), object);
            return declaration == null ? null : withSource(code(declaration), ScopeSnapshot.source(object, root));
        }
        if (object instanceof TypeParameter && object.eContainer() instanceof Type) {
            String parameter = asWritten(document, resource.getSourceMap(), object);
            String type = ((Type) object.eContainer()).getName();
            return parameter == null ? null : code(parameter) + (type == null ? "" : "\n\nParameter of type " + type);
        }
        return null;
    }

    /**
     * A member segment of a path: the member's declaration and its class; for
     * the last segment, also the type of the path if it is a set.
     */
    private static String segment(MemberSegment segment, EObject root) {
        Variable member = segment.getMember();
        if (member == null || member.eIsProxy()) return null;
        EObject owner = member.eContainer();
        String note = owner instanceof NamedEntity && ((NamedEntity) owner).getName() != null
            ? "Member of class " + ((NamedEntity) owner).getName() : null;
        if (segment.getNext() == null) {
            PathElement first = segment;
            while (first instanceof MemberSegment && ((MemberSegment) first).getPrevious() != null) {
                first = ((MemberSegment) first).getPrevious();
            }
            if (first instanceof VariableReference) {
                // A member of each object of a set: the path is a set of them.
                String path = typeName(((VariableReference) first).getInferredType());
                String declared = typeName(member.getDeclaredType());
                if (path != null && path.endsWith("{}") && !path.equals(declared)) {
                    note = (note == null ? "" : note + "\n\n") + "The path is a set: `" + path + "`";
                }
            }
        }
        return variable(member, root, note);
    }

    /** The text of an object as written, on one line, without a final semicolon; null if not traced. */
    private static String asWritten(ParsedDocument document, SourceMap map, EObject object) {
        Token start = map.start(object);
        Token stop = map.stop(object);
        if (start == null || stop == null) return null;
        String text = document.text.substring(document.positions.utf16Offset(start.getStartIndex()),
            document.positions.utf16Offset(stop.getStopIndex() + 1));
        text = text.replaceAll("\\s+", " ").trim();
        return text.endsWith(";") ? text.substring(0, text.length() - 1).trim() : text;
    }

    private static String variable(Variable variable, EObject root) {
        return variable(variable, root, null);
    }

    /** A variable's declaration, then the note if any, then its documentation and library. */
    private static String variable(Variable variable, EObject root, String note) {
        String type = typeName(variable.getDeclaredType());
        if (type == null) {
            // A class, which type inference does not cover yet: as written.
            type = ScopeSnapshot.typeName(variable.getDomain());
            if (type != null && Boolean.TRUE.equals(variable.getCollection())) type += " {}";
        }
        String declaration = (type == null ? "" : type + " ") + variable.getName();
        return withSource(code(declaration) + (note == null ? "" : "\n\n" + note), ScopeSnapshot.source(variable, root));
    }

    private static String operator(CustomOperator operator, EObject root) {
        return withSource(code(ScopeSnapshot.operator(operator, root).signature()),
            ScopeSnapshot.source(operator, root));
    }

    private static String named(NamedEntity entity, String kind, EObject root) {
        if (entity.getName() == null) return null;
        return withSource(code(kind + entity.getName()), ScopeSnapshot.source(entity, root));
    }

    private static String withSource(String text, ScopeSnapshot.Source source) {
        StringBuilder result = new StringBuilder(text);
        if (source.documentation != null) result.append("\n\n").append(source.documentation);
        if (!source.own && source.root != null) result.append("\n\nFrom ").append(source.root);
        return result.toString();
    }

    /**
     * A type as CRML writes it, e.g. {@code Boolean} or {@code Real {}} for a
     * set; null if unknown.
     */
    static String typeName(ValueType type) {
        if (type == null || type.isUnknown()) return null;
        BuiltinType builtin = type.getBuiltinType();
        String name = null;
        for (Map.Entry<String, BuiltinType> entry : BuiltIns.TYPES.entrySet()) {
            if (entry.getValue() == builtin) name = entry.getKey();
        }
        if (name == null) return null;
        return type.isSet() ? name + " {}" : name;
    }

    private static String code(String crml) {
        return "```crml\n" + crml + "\n```";
    }

    private static MarkupContent content(String markdown, boolean supported) {
        if (supported) return new MarkupContent(MarkupKind.MARKDOWN, markdown);
        return new MarkupContent(MarkupKind.PLAINTEXT,
            markdown.replace("```crml\n", "").replace("\n```", "").replace("`", ""));
    }
}
