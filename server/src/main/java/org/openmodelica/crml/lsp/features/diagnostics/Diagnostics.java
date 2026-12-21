package org.openmodelica.crml.lsp.features.diagnostics;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.antlr.v4.runtime.Token;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.openmodelica.crml.language.workspace.CrmlDiagnostic.Kind;
import org.openmodelica.crml.language.workspace.CrmlDiagnostic;
import org.openmodelica.crml.language.workspace.CrmlResource;
import org.openmodelica.crml.language.workspace.CrmlWorkspace;
import org.openmodelica.crml.language.workspace.SourceMap;
import org.openmodelica.crml.lsp.document.ParsedDocument;
import org.openmodelica.crml.lsp.document.SourceRanges;
import org.openmodelica.crml.model.metamodel.CRMLPackage;
import org.openmodelica.crml.model.metamodel.NamedEntity;
import org.openmodelica.crml.model.metamodel.VariableReference;

/** Turns what the parser and the CRML front end found into LSP diagnostics. */
public final class Diagnostics {
    public static final String SOURCE = "crml";
    /** The first stack frames of the CRML front end, for bug reports. */
    private static final String CRML_PACKAGE = "org.openmodelica.crml.";

    private Diagnostics() {
    }

    /** The syntax errors of the document, at the offending characters. */
    public static List<Diagnostic> syntax(ParsedDocument document) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        for (ParsedDocument.SyntaxError error : document.errors) {
            diagnostics.add(new Diagnostic(document.positions.range(error.start, error.end), error.message,
                DiagnosticSeverity.Error, SOURCE));
        }
        return diagnostics;
    }

    /**
     * The problems of a document that {@link CrmlWorkspace#validate(CrmlResource)}
     * has just validated, without syntax errors (see {@link #syntax}): what
     * loading and the stages reported, and the findings of validation, each
     * at the token of the object it is about; one without a position is at
     * the name of the model.
     */
    public static List<Diagnostic> of(CrmlResource resource, ParsedDocument document) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        for (CrmlDiagnostic problem : resource.getDiagnostics()) {
            Diagnostic converted = convert(problem, resource, document);
            if (converted != null) diagnostics.add(converted);
        }
        return withoutFollowOnErrors(diagnostics);
    }

    /** The dependency problems that leave the operators of a dependency out of scope. */
    private static final Set<String> DEPENDENCY_PROBLEMS = Set.of(
        Kind.MISSING_DEPENDENCY.name(), Kind.BROKEN_DEPENDENCY.name(), Kind.AMBIGUOUS_DEPENDENCY.name());
    /** How the front end starts an error for a call that no operator in scope matches. */
    static final String UNRESOLVED_CALL = "Unresolved operator call ";

    /**
     * Without the calls no operator in scope matches if a dependency is
     * missing or broken: the operators likely come from it, and the
     * dependency's error already says what is wrong. Ambiguous calls stay.
     */
    private static List<Diagnostic> withoutFollowOnErrors(List<Diagnostic> diagnostics) {
        boolean dependencyProblem = diagnostics.stream()
            .anyMatch(d -> d.getCode() != null && DEPENDENCY_PROBLEMS.contains(d.getCode().getLeft()));
        if (!dependencyProblem) return diagnostics;
        diagnostics.removeIf(d -> d.getCode() != null && Kind.OPERATOR_CALL.name().equals(d.getCode().getLeft())
            && d.getMessage().getLeft().startsWith(UNRESOLVED_CALL));
        return diagnostics;
    }

    private static Diagnostic convert(CrmlDiagnostic crml, CrmlResource resource, ParsedDocument document) {
        if (crml.getKind() == Kind.SYNTAX) return null; // reported by syntax(), with exact ranges
        Range range = subjectRange(crml, resource, document);
        if (range == null) range = at(document, crml.getLine(), crml.getColumn());
        Diagnostic converted;
        if (crml.getCause() != null) {
            // The front end failed with an exception rather than reporting a problem.
            Throwable cause = crml.getCause();
            converted = new Diagnostic(range,
                "The model could not be checked: " + crml.getMessage() + " (" + cause.getClass().getSimpleName()
                    + where(cause) + "). This is likely a CRML compiler bug; the model may still be valid.",
                DiagnosticSeverity.Warning, SOURCE);
        } else {
            converted = new Diagnostic(range, crml.getMessage(), severity(crml), SOURCE);
        }
        converted.setCode(crml.getKind().name());
        return converted;
    }

    private static DiagnosticSeverity severity(CrmlDiagnostic diagnostic) {
        switch (diagnostic.getSeverity()) {
            case ERROR:
                return DiagnosticSeverity.Error;
            case WARNING:
                return DiagnosticSeverity.Warning;
            default:
                return DiagnosticSeverity.Information;
        }
    }

    /**
     * Where the object a finding of validation is about is in the text, for
     * the finding's range; null if the finding has none, or it is not traced
     * in this document. The whole object, e.g. a constructor call
     * {@code new Pump (cav is false)}, but:
     * <ul>
     * <li>a name or a path, for its reference: the name, the first segment;
     *     a member segment is an object of its own;</li>
     * <li>a declaration: its name;</li>
     * <li>the model or library: its name.</li>
     * </ul>
     */
    private static Range subjectRange(CrmlDiagnostic crml, CrmlResource resource, ParsedDocument document) {
        Object subject = crml.getData().isEmpty() ? null : crml.getData().get(0);
        Object feature = crml.getData().size() > 1 ? crml.getData().get(1) : null;
        SourceMap map = resource.getSourceMap();
        if (!(subject instanceof EObject) || map == null || ((EObject) subject).eResource() != resource) return null;
        EObject object = (EObject) subject;
        if (object == resource.getRoot()) return nameRange(document);
        if (object instanceof VariableReference && feature == CRMLPackage.Literals.VARIABLE_REFERENCE__VARIABLE) {
            Token name = map.start(object);
            return SourceRanges.range(document, name, name);
        }
        if (object instanceof NamedEntity) {
            Token name = SourceRanges.nameToken(document, map, (NamedEntity) object);
            if (name != null) return SourceRanges.range(document, name, name);
        }
        return SourceRanges.of(document, map, object);
    }

    /**
     * The token starting at an ANTLR line (1-based) and column (code points);
     * the name of the model if there is no position, an empty range if no
     * token starts there.
     */
    static Range at(ParsedDocument document, int line, int column) {
        if (line <= 0) return nameRange(document);
        for (Token token : document.tokens) {
            if (token.getLine() == line && token.getCharPositionInLine() == column
                && token.getChannel() == Token.DEFAULT_CHANNEL) {
                return document.positions.range(token.getStartIndex(), token.getStopIndex() + 1);
            }
        }
        Position position = new Position(Math.min(line - 1, document.positions.lineCount() - 1), column);
        return new Range(position, position);
    }

    /** " at Class.java:line", the first CRML frame of a stack trace. */
    private static String where(Throwable e) {
        for (StackTraceElement frame : e.getStackTrace()) {
            if (frame.getClassName().startsWith(CRML_PACKAGE)) return " at " + frame.getFileName() + ":" + frame.getLineNumber();
        }
        return "";
    }

    public static Range nameRange(ParsedDocument document) {
        if (document.tree.id() != null) {
            Token name = document.tree.id().getStart();
            return document.positions.range(name.getStartIndex(), name.getStopIndex() + 1);
        }
        return document.positions.range(0, 0);
    }
}
