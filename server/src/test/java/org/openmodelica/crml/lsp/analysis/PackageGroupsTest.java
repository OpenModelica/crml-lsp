package org.openmodelica.crml.lsp.analysis;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.openmodelica.crml.lsp.packages.PackagesTest.packageFile;
import static org.openmodelica.crml.lsp.packages.PackagesTest.write;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.eclipse.lsp4j.Diagnostic;
import org.eclipse.lsp4j.DiagnosticSeverity;
import org.eclipse.lsp4j.FileChangeType;
import org.eclipse.lsp4j.FileEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openmodelica.crml.lsp.Samples;
import org.openmodelica.crml.lsp.document.ParsedDocument;
import org.openmodelica.crml.lsp.features.translation.Translations;
import org.openmodelica.crml.lsp.packages.Packages;

/**
 * Package groups: the CRML files of a root package are analysed together,
 * from disk unless open, and apart from those of other packages.
 */
class PackageGroupsTest {
    static final String LIBRARY = "library L is {\n  Operator [Boolean] 'twice' Boolean b = b and b;\n};";
    static final String OTHER_LIBRARY = "library L is {\n  Operator [Boolean] 'thrice' Boolean b = b and b;\n};";
    static final String MODEL = "model M is L union {\n  Boolean a is external;\n  Boolean b is 'twice' a;\n};";
    static final String OTHER_MODEL = "model M is L union {\n  Boolean a is external;\n  Boolean b is 'thrice' a;\n};";

    @TempDir
    Path tmp;

    private final Groups groups = new Groups();

    /** The errors of a document, as code: message. */
    private List<String> errors(String uri, String text) {
        List<Diagnostic> diagnostics = groups.of(uri).diagnose(uri, ParsedDocument.parse(text));
        return diagnostics.stream().filter(d -> d.getSeverity() == DiagnosticSeverity.Error)
            .map(d -> (d.getCode() == null ? "" : d.getCode().getLeft()) + ": " + d.getMessage().getLeft())
            .collect(Collectors.toList());
    }

    private static boolean missingL(List<String> errors) {
        return errors.stream().anyMatch(e -> e.startsWith("MISSING_DEPENDENCY: No file declares the dependency L"));
    }

    private Path pack(String name) throws IOException {
        Path folder = tmp.resolve(name);
        packageFile(folder, "", name);
        return folder;
    }

    private static String uri(Path file) {
        return Packages.uri(file);
    }

    private static FileEvent event(Path file, FileChangeType type) {
        return new FileEvent(uri(file), type);
    }

    @Test
    void seesTheLibrariesOfItsPackageWithoutOpeningThem() throws IOException {
        Path a = pack("A");
        write(a.resolve("L.crml"), LIBRARY);
        assertEquals(List.of(), errors(uri(a.resolve("M.crml")), MODEL));
    }

    @Test
    void seesTheLibrariesOfSubpackagesButNotOfOtherFolders() throws IOException {
        Path a = pack("A");
        packageFile(a.resolve("Sub"), "A", "Sub");
        write(a.resolve("Sub").resolve("L.crml"), LIBRARY);
        assertEquals(List.of(), errors(uri(a.resolve("M.crml")), MODEL));

        Path b = pack("B");
        write(b.resolve("resources").resolve("L.crml"), LIBRARY);
        assertTrue(missingL(errors(uri(b.resolve("M.crml")), MODEL)), "resources is not a package folder");
    }

    @Test
    void documentsInNoPackageOfNoWorkspaceFolderSeeOnlyOpenDocuments() throws IOException {
        Path loose = tmp.resolve("loose");
        write(loose.resolve("L.crml"), LIBRARY);
        assertTrue(missingL(errors(uri(loose.resolve("M.crml")), MODEL)));
    }

    // ── Loose files: CRML files of the workspace folders in no package ──

    @Test
    void documentsInNoPackageSeeTheLooseFilesOfTheWorkspaceFolders() throws IOException {
        groups.workspaceFolders(List.of(tmp), List.of());
        write(tmp.resolve("libraries").resolve("deeper").resolve("L.crml"), LIBRARY);
        assertEquals(List.of(), errors(uri(tmp.resolve("M.crml")), MODEL), "in any folder");
        assertEquals(List.of(), errors(uri(tmp.resolve("models").resolve("M.crml")), MODEL), "from any folder");
    }

    @Test
    void looseFilesAndPackagesDoNotSeeEachOther() throws IOException {
        groups.workspaceFolders(List.of(tmp), List.of());
        Path a = pack("A");
        write(a.resolve("L.crml"), LIBRARY);
        assertTrue(missingL(errors(uri(tmp.resolve("M.crml")), MODEL)), "A's L is in a package");

        Path b = pack("B");
        Path loose = tmp.resolve("loose").resolve("L.crml");
        write(loose, OTHER_LIBRARY);
        groups.filesChanged(List.of(event(loose, FileChangeType.Created)), List.of());
        assertTrue(missingL(errors(uri(b.resolve("M.crml")), MODEL)), "the loose L is in no package");
        assertEquals(List.of(), errors(uri(tmp.resolve("M.crml")), OTHER_MODEL));
        // A folder in a package folder that is no package folder itself holds loose files.
        Files.delete(loose);
        Path resources = a.resolve("resources").resolve("L.crml");
        write(resources, OTHER_LIBRARY);
        groups.filesChanged(List.of(event(loose, FileChangeType.Deleted), event(resources, FileChangeType.Created)),
            List.of());
        assertEquals(List.of(), errors(uri(tmp.resolve("M.crml")), OTHER_MODEL));
    }

    @Test
    void skipsHiddenFoldersAndNodeModules() throws IOException {
        groups.workspaceFolders(List.of(tmp), List.of());
        write(tmp.resolve(".history").resolve("L.crml"), LIBRARY);
        write(tmp.resolve("node_modules").resolve("x").resolve("L.crml"), LIBRARY);
        String model = uri(tmp.resolve("M.crml"));
        assertTrue(missingL(errors(model, MODEL)), "not ambiguous either");
        assertEquals(Set.of(), groups.filesChanged(List.of(event(tmp.resolve(".history").resolve("L.crml"),
            FileChangeType.Changed)), List.of(model)));
    }

    @Test
    void readsLooseFilesThatChangeOnDisk() throws IOException {
        groups.workspaceFolders(List.of(tmp), List.of());
        Path library = tmp.resolve("lib").resolve("L.crml");
        String model = uri(tmp.resolve("M.crml"));
        assertTrue(missingL(errors(model, MODEL)));

        write(library, LIBRARY);
        assertEquals(Set.of(model), groups.filesChanged(List.of(event(library, FileChangeType.Created)), List.of(model)));
        assertEquals(List.of(), errors(model, MODEL));

        Files.delete(library);
        assertEquals(Set.of(model), groups.filesChanged(List.of(event(library, FileChangeType.Deleted)), List.of(model)));
        assertTrue(missingL(errors(model, MODEL)));
    }

    @Test
    void aClosedLooseDocumentIsReadFromDiskAgain() throws IOException {
        groups.workspaceFolders(List.of(tmp), List.of());
        Path library = tmp.resolve("L.crml");
        write(library, OTHER_LIBRARY);
        String model = uri(tmp.resolve("M.crml"));
        assertEquals(List.of(), errors(uri(library), LIBRARY));
        assertEquals(List.of(), errors(model, MODEL));
        groups.close(uri(library), List.of(model));
        List<String> afterClose = errors(model, MODEL);
        assertFalse(afterClose.isEmpty(), "'twice' is gone with the editor's text");
        assertFalse(missingL(afterClose), "L is still there, as on disk");
    }

    @Test
    void movesLooseFilesIntoAPackageThatAppears() throws IOException {
        groups.workspaceFolders(List.of(tmp), List.of());
        Path p = tmp.resolve("P");
        write(p.resolve("L.crml"), LIBRARY);
        String model = uri(tmp.resolve("M.crml"));
        assertEquals(List.of(), errors(model, MODEL));

        packageFile(p, "", "P");
        Path packageMo = p.resolve(Packages.PACKAGE_FILE);
        assertEquals(Set.of(model), groups.filesChanged(List.of(event(packageMo, FileChangeType.Created)), List.of(model)));
        assertTrue(missingL(errors(model, MODEL)), "L is in P now");

        Files.delete(packageMo);
        assertEquals(Set.of(model), groups.filesChanged(List.of(event(packageMo, FileChangeType.Deleted)), List.of(model)));
        assertEquals(List.of(), errors(model, MODEL), "loose again");
    }

    @Test
    void followsTheWorkspaceFolders() throws IOException {
        Path first = tmp.resolve("first");
        Path second = tmp.resolve("second");
        write(second.resolve("L.crml"), LIBRARY);
        String model = uri(first.resolve("M.crml"));
        String packaged = uri(pack("A").resolve("M.crml"));
        assertEquals(Set.of(model), groups.workspaceFolders(List.of(first), List.of(model, packaged)),
            "the documents in no package");
        assertTrue(missingL(errors(model, MODEL)));
        groups.workspaceFolders(List.of(first, second), List.of(model));
        assertEquals(List.of(), errors(model, MODEL));
        assertEquals(Set.of(), groups.workspaceFolders(List.of(first, second), List.of(model)), "no change");
    }

    @Test
    void packagesMayDeclareTheSameLibrary() throws IOException {
        Path a = pack("A");
        Path b = pack("B");
        write(a.resolve("L.crml"), LIBRARY);
        write(b.resolve("L.crml"), OTHER_LIBRARY);
        // Open too: open documents of other packages are not seen either.
        assertEquals(List.of(), errors(uri(a.resolve("L.crml")), LIBRARY));
        assertEquals(List.of(), errors(uri(b.resolve("L.crml")), OTHER_LIBRARY));
        assertEquals(List.of(), errors(uri(a.resolve("M.crml")), MODEL));
        assertEquals(List.of(), errors(uri(b.resolve("M.crml")), OTHER_MODEL));
        assertEquals(Set.of(a, b), groups.roots());
    }

    @Test
    void anOpenDocumentReplacesItsFileUntilItIsClosed() throws IOException {
        Path a = pack("A");
        write(a.resolve("L.crml"), OTHER_LIBRARY);
        String library = uri(a.resolve("L.crml"));
        String model = uri(a.resolve("M.crml"));
        assertEquals(List.of(), errors(library, LIBRARY));
        assertEquals(List.of(), errors(model, MODEL));

        groups.close(library, List.of(model));
        List<String> afterClose = errors(model, MODEL);
        assertFalse(afterClose.isEmpty(), "'twice' is gone with the editor's text");
        assertFalse(missingL(afterClose), "L is still there, as on disk");
    }

    @Test
    void aFileIsLoadedOnceHoweverTheClientSpellsItsUri() throws IOException {
        Path a = pack("A");
        write(a.resolve("L.crml"), LIBRARY);
        String spelled = uri(a.resolve("L.crml")).replace("file:///", "file:/");
        assertFalse(spelled.equals(uri(a.resolve("L.crml"))));
        assertEquals(List.of(), errors(spelled, LIBRARY));
        assertEquals(List.of(), errors(uri(a.resolve("M.crml")), MODEL), "L is not ambiguous");
    }

    @Test
    void readsFilesThatChangeOnDisk() throws IOException {
        Path a = pack("A");
        Path library = a.resolve("L.crml");
        String model = uri(a.resolve("M.crml"));
        assertTrue(missingL(errors(model, MODEL)));

        write(library, LIBRARY);
        assertEquals(Set.of(model), groups.filesChanged(List.of(event(library, FileChangeType.Created)), List.of(model)));
        assertEquals(List.of(), errors(model, MODEL));

        write(library, OTHER_LIBRARY);
        assertEquals(Set.of(model), groups.filesChanged(List.of(event(library, FileChangeType.Changed)), List.of(model)));
        assertFalse(errors(model, MODEL).isEmpty());

        Files.delete(library);
        assertEquals(Set.of(model), groups.filesChanged(List.of(event(library, FileChangeType.Deleted)), List.of(model)));
        assertTrue(missingL(errors(model, MODEL)));
    }

    @Test
    void anOpenFileKeepsTheEditorsText() throws IOException {
        Path a = pack("A");
        Path library = a.resolve("L.crml");
        write(library, OTHER_LIBRARY);
        String model = uri(a.resolve("M.crml"));
        assertEquals(List.of(), errors(uri(library), LIBRARY));
        assertEquals(Set.of(), groups.filesChanged(List.of(event(library, FileChangeType.Changed)),
            List.of(model, uri(library))));
        assertEquals(List.of(), errors(model, MODEL));
    }

    @Test
    void regroupsWhenAPackageAppearsOrGoes() throws IOException {
        Path p = tmp.resolve("P");
        write(p.resolve("L.crml"), LIBRARY);
        String model = uri(p.resolve("M.crml"));
        assertTrue(missingL(errors(model, MODEL)), "in the default group");

        packageFile(p, "", "P");
        Path packageMo = p.resolve(Packages.PACKAGE_FILE);
        assertEquals(Set.of(model), groups.filesChanged(List.of(event(packageMo, FileChangeType.Created)), List.of(model)));
        assertEquals(List.of(), errors(model, MODEL), "in P's group");

        Files.delete(packageMo);
        assertEquals(Set.of(model), groups.filesChanged(List.of(event(packageMo, FileChangeType.Deleted)), List.of(model)));
        assertTrue(missingL(errors(model, MODEL)), "back in the default group");
        assertEquals(Set.of(), groups.roots());
    }

    @Test
    void dropsAGroupWhenItsLastDocumentCloses() throws IOException {
        Path a = pack("A");
        String first = uri(a.resolve("M.crml"));
        String second = uri(a.resolve("N.crml"));
        errors(first, MODEL);
        errors(second, MODEL);
        groups.close(first, List.of(second));
        assertEquals(Set.of(a), groups.roots());
        groups.close(second, List.of());
        assertEquals(Set.of(), groups.roots());
    }

    @Test
    void translatesIntoThePackageOfTheOutputFolder() throws IOException {
        Path a = pack("A");
        packageFile(a.resolve("Sub"), "A", "Sub");
        String speed = uri(a.resolve("Sub").resolve("Speed.crml"));
        Translations.Outcome outcome = groups.of(speed).translate(speed, ParsedDocument.parse(Samples.SPEED),
            "Requirements", uri(a.resolve("Sub")));
        assertTrue(outcome.result.translated, outcome.result.message);
        assertEquals("A.Sub", outcome.result.within);
        assertTrue(outcome.result.modelica.startsWith("within A.Sub;\nmodel Speed\n"), outcome.result.modelica);
        assertTrue(outcome.result.runtimeLibrary.startsWith("within A;\npackage CRMLtoModelica"));
        assertEquals(uri(a), outcome.result.runtimeLibraryFolder);
        assertEquals(1, outcome.result.notes.size(), outcome.result.notes.toString());

        // Elsewhere, as the setting says, and the runtime library next to the model.
        Translations.Outcome outside = groups.of(speed).translate(speed, ParsedDocument.parse(Samples.SPEED),
            "Requirements", uri(tmp));
        assertTrue(outside.result.modelica.startsWith("within Requirements;\n"));
        assertEquals(null, outside.result.runtimeLibraryFolder);
        assertTrue(outside.result.runtimeLibrary.startsWith("package CRMLtoModelica"));
    }

    @Test
    void refusesToWriteAClassThatIsNotNamedLikeItsFileIntoAPackage() throws IOException {
        Path a = pack("A");
        String speeds = uri(a.resolve("Speeds.crml"));
        Translations.Outcome outcome = groups.of(speeds).translate(speeds, ParsedDocument.parse(Samples.SPEED), "", uri(a));
        assertFalse(outcome.result.translated);
        assertEquals("In package A, Speeds.mo must define the class Speeds, but the model is Speed: rename the file or the model.",
            outcome.result.message);
    }
}
