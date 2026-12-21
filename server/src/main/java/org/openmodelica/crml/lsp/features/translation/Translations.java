package org.openmodelica.crml.lsp.features.translation;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.antlr.v4.runtime.Token;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.Range;
import org.openmodelica.crml.language.workspace.CrmlResource;
import org.openmodelica.crml.language.workspace.SourceMap;
import org.openmodelica.crml.language.workspace.SourcePosition;
import org.openmodelica.crml.lsp.document.ParsedDocument;
import org.openmodelica.crml.lsp.features.diagnostics.Diagnostics;
import org.openmodelica.crml.lsp.packages.Packages;

/**
 * The translation of a CRML model to Modelica, as the {@code crml/translate}
 * request gives it: what the client writes, and the problems of the
 * translation as diagnostics of the CRML document.
 */
public final class Translations {
    /** The name of the request, which the extension sends. */
    public static final String METHOD = "crml/translate";
    /** Where the compiler jar keeps the Modelica library the generated code uses. */
    static final String RUNTIME_LIBRARY = "modelica_libraries/CRMLtoModelica.mo";
    /** The source of the diagnostics of a translation, beside the front end's. */
    static final String SOURCE = "crml → Modelica";

    private static String runtimeLibrary;

    private Translations() {
    }

    /** The parameters of {@code crml/translate}. */
    public static final class Params {
        /** The document to translate. */
        public String uri;
        /** Its text, e.g. with unsaved changes; null for the text of the open document. */
        public String text;
        /**
         * The package the generated class is placed in, as the 'within'
         * clause, unless {@link #outputFolder} is a package folder; empty or
         * null for the top level.
         */
        public String within;
        /**
         * The folder the client writes the Modelica file to, as a URI; null
         * if it does not say. If it is a package folder, the class is placed
         * in that package, whatever {@link #within} says.
         */
        public String outputFolder;
    }

    /** The result of {@code crml/translate}. */
    public static final class Result {
        /** True if there is Modelica to write; else {@link #message} says why not. */
        public boolean translated;
        /** Why the document was not translated; null if it was. */
        public String message;
        /** The name of the CRML model, which is also that of the generated Modelica class. */
        public String modelName;
        /** The Modelica text of the model, starting with its 'within' clause. */
        public String modelica;
        /** The package named by the 'within' clause of {@link #modelica}; empty for the top level. */
        public String within;
        /** CRMLtoModelica.mo, the library the generated code uses, with a 'within' clause if it goes into a package. */
        public String runtimeLibrary;
        /** The folder to write {@link #runtimeLibrary} to, as a URI; null for the folder of the Modelica file. */
        public String runtimeLibraryFolder;
        /** What the user should know about where the files go, e.g. that a package overrides the 'within' asked for. */
        public List<String> notes = new ArrayList<>();
        /** How many elements of the model were dropped or translated wrongly (ERROR), and translated otherwise than asked (WARNING). */
        public int errors;
        public int warnings;
        /** How many elements of other files, such as operators of a library, were dropped or translated wrongly. */
        public int errorsElsewhere;

        public static Result refused(String message) {
            Result result = new Result();
            result.message = message;
            return result;
        }
    }

    /** A result, and the diagnostics to publish for the document with it. */
    public static final class Outcome {
        public final Result result;
        public final List<Diagnostic> diagnostics;

        public Outcome(Result result, List<Diagnostic> diagnostics) {
            this.result = result;
            this.diagnostics = diagnostics;
        }
    }

    /**
     * Where the generated files go, as the folder they are written to
     * decides: in a package folder, the class is placed in its package and
     * the runtime library in its root package; elsewhere, as the setting says.
     */
    public static final class Placement {
        /** The package of the 'within' clause; empty for the top level. */
        public String within = "";
        /** Why the model is not translated; null if it is. */
        public String refusal;
        public final List<String> notes = new ArrayList<>();
        /** The folder of CRMLtoModelica.mo; null for that of the Modelica file. */
        public Path runtimeLibraryFolder;
        /** The package CRMLtoModelica.mo is placed in; null for the top level, as it is written. */
        String runtimeLibraryWithin;

        /** CRMLtoModelica.mo as it is written here. */
        public String runtimeLibrary(String library) {
            return runtimeLibraryWithin == null ? library : "within " + runtimeLibraryWithin + ";\n" + library;
        }
    }

    /**
     * Where the files of a translated model go.
     *
     * @param outputFolder the folder the Modelica file is written to; null if unknown
     * @param setting the 'within' the user asked for, used outside packages
     * @param modelName the name of the model, which is that of the class
     * @param className the name of the class the Modelica file must hold
     *     inside a package: that of the CRML file; null if that is no name
     */
    public static Placement place(Path outputFolder, String setting, String modelName, String className) {
        Placement placement = new Placement();
        String asked = setting == null ? "" : setting.trim();
        if (outputFolder == null || !Packages.isPackage(outputFolder)) {
            placement.within = asked;
            return placement;
        }
        String file = (className == null ? modelName : className) + ".mo";
        String pack = Packages.qualifiedName(outputFolder);
        if (!modelName.equals(className)) {
            placement.refusal = "In package " + pack + ", " + file + " must define the class "
                + (className == null ? "named like the file" : className) + ", but the model is " + modelName
                + ": rename the file or the model.";
            return placement;
        }
        placement.within = pack;
        if (!asked.isEmpty() && !asked.equals(pack)) {
            placement.notes.add("crml.translation.within is " + asked + ", but " + file + " is written into package "
                + pack + ", so it is placed in " + pack + ".");
        }

        // Modelica finds CRMLtoModelica by looking outwards from the model,
        // which stops at an encapsulated package: then it goes next to the model.
        Path root = Packages.root(outputFolder);
        boolean encapsulated = false;
        for (Path folder = outputFolder; !folder.equals(root); folder = folder.getParent()) {
            Packages.Declaration declaration = Packages.declaration(folder);
            if (declaration != null && declaration.encapsulated) encapsulated = true;
        }
        placement.runtimeLibraryFolder = encapsulated ? outputFolder : root;
        placement.runtimeLibraryWithin = Packages.qualifiedName(placement.runtimeLibraryFolder);
        return placement;
    }

    /** The Modelica file text as the compiler's command line writes it. */
    public static String modelicaFile(String within, String modelica) {
        return "within " + (within == null ? "" : within.trim()) + ";\n" + modelica + "\n";
    }

    /**
     * True if a problem is about the model itself, rather than another file:
     * the translation also translates every operator of the libraries the
     * model uses, called or not.
     */
    public static boolean inDocument(org.openmodelica.crml.compiler.crmlcv2.Diagnostic problem, CrmlResource resource) {
        EObject source = problem.crmlSource();
        return source == null || source.eResource() == resource;
    }

    /**
     * A problem of the translation as a diagnostic of the document. One in the
     * document is on the element it is about. One in another file, such as an
     * operator of a library, is on the name of the model, says where it is,
     * and is at most a warning: what the model uses may well be complete.
     */
    static Diagnostic diagnostic(org.openmodelica.crml.compiler.crmlcv2.Diagnostic problem,
                                 CrmlResource resource, ParsedDocument document) {
        EObject source = problem.crmlSource();
        Range range = null;
        String message = "Modelica translation: " + problem.message();
        DiagnosticSeverity severity = severity(problem.severity());
        if (inDocument(problem, resource)) {
            SourceMap map = resource.getSourceMap();
            Token start = source == null || map == null ? null : map.start(source);
            Token stop = source == null || map == null ? null : map.stop(source);
            if (start != null && stop != null) {
                range = document.positions.range(start.getStartIndex(), stop.getStopIndex() + 1);
            }
        } else {
            SourcePosition position = SourcePosition.of(source);
            if (position != null) {
                String file = position.getLocation().substring(position.getLocation().lastIndexOf('/') + 1);
                message = "Modelica translation, in " + file + ":" + position.getLine() + ": " + problem.message();
            }
            if (severity == DiagnosticSeverity.Error) severity = DiagnosticSeverity.Warning;
        }
        if (range == null) range = Diagnostics.nameRange(document);
        Diagnostic diagnostic = new Diagnostic(range, message, severity, SOURCE);
        diagnostic.setCode(problem.category().name());
        return diagnostic;
    }

    public static List<Diagnostic> diagnostics(List<org.openmodelica.crml.compiler.crmlcv2.Diagnostic> problems,
                                        CrmlResource resource, ParsedDocument document) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        for (org.openmodelica.crml.compiler.crmlcv2.Diagnostic problem : problems) {
            diagnostics.add(diagnostic(problem, resource, document));
        }
        return diagnostics;
    }

    private static DiagnosticSeverity severity(org.openmodelica.crml.compiler.crmlcv2.Diagnostic.Severity severity) {
        switch (severity) {
            case ERROR: return DiagnosticSeverity.Error;
            case WARNING: return DiagnosticSeverity.Warning;
            default: return DiagnosticSeverity.Information;
        }
    }

    /** CRMLtoModelica.mo, from the compiler jar. */
    public static synchronized String runtimeLibrary() {
        if (runtimeLibrary == null) {
            try (InputStream in = Translations.class.getClassLoader().getResourceAsStream(RUNTIME_LIBRARY)) {
                if (in == null) throw new IllegalStateException(RUNTIME_LIBRARY + " is missing from the compiler");
                runtimeLibrary = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return runtimeLibrary;
    }
}
