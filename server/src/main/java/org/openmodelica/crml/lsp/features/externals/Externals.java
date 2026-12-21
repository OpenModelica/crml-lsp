package org.openmodelica.crml.lsp.features.externals;

import java.util.List;

import org.eclipse.lsp4j.Diagnostic;
import org.openmodelica.crml.compiler.externals.ExternalsExtractor;
import org.openmodelica.crml.compiler.externals.ExternalsJson;
import org.openmodelica.crml.compiler.externals.ExternalsManifest;
import org.openmodelica.crml.model.metamodel.Library;

/**
 * The externals file of a CRML model or library, as the {@code crml/externals}
 * request gives it: the classes with their external variables and
 * requirements, the external variables, external sets, instances and
 * requirements of the model, in the compiler's format (schema
 * {@code crml-externals/0.1}), byte for byte what its command line writes with
 * {@code --externals-json}. The client writes it next to the Modelica file,
 * named as the compiler names it.
 */
public final class Externals {
    /** The name of the request, which the extension sends. */
    public static final String METHOD = "crml/externals";

    private Externals() {
    }

    /** The parameters of {@code crml/externals}. */
    public static final class Params {
        /** The document to export the externals of. */
        public String uri;
        /** Its text, e.g. with unsaved changes; null for the text of the open document. */
        public String text;
    }

    /** The result of {@code crml/externals}. */
    public static final class Result {
        /** True if there is a file to write; else {@link #message} says why not. */
        public boolean exported;
        /** Why nothing was exported; null if it was. */
        public String message;
        /** The name of the model or library. */
        public String name;
        /** The text of the externals file, ending with a newline. */
        public String json;
        /** How many of each are listed: the classes, and the externals, external sets, instances and requirements of the model. */
        public int classes;
        public int externals;
        public int sets;
        public int instances;
        public int requirements;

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
     * The externals file of a model or library without errors.
     *
     * @param root a linked model or library
     * @param sourceFileName the name of its CRML file, without folders, which the file records
     */
    public static Result of(Library root, String sourceFileName) {
        ExternalsManifest manifest = ExternalsExtractor.extract(root, sourceFileName);
        Result result = new Result();
        result.exported = true;
        result.name = root.getName();
        result.json = ExternalsJson.write(manifest);
        result.classes = manifest.classes().size();
        result.externals = manifest.externals().size();
        result.sets = manifest.sets().size();
        result.instances = manifest.instances().size();
        result.requirements = manifest.requirements().size();
        return result;
    }
}
