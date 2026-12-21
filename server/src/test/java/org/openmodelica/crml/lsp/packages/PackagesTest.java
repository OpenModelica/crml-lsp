package org.openmodelica.crml.lsp.packages;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openmodelica.crml.lsp.features.translation.Translations;

/** Package folders, their declarations, and where translated files go in them. */
public class PackagesTest {
    @TempDir
    Path tmp;

    public static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }

    public static void packageFile(Path folder, String within, String name) throws IOException {
        write(folder.resolve(Packages.PACKAGE_FILE),
            (within == null ? "" : "within " + within + ";\n") + "package " + name + "\nend " + name + ";\n");
    }

    @Test
    void readsPackageDeclarations() {
        Packages.Declaration top = Packages.declaration("within;\npackage Lib\nend Lib;\n");
        assertEquals("", top.within);
        assertEquals("Lib", top.qualifiedName());
        assertEquals("Lib", Packages.declaration("package Lib \"Requirements\"\nend Lib;").qualifiedName());
        assertEquals("A.B.C", Packages.declaration("within A.B;\npackage C\nend C;").qualifiedName());
        assertEquals("A.B.C", Packages.declaration("﻿// header\n/* block\n comment */ within A . B ; package // why\n C end C;").qualifiedName());
        Packages.Declaration encapsulated = Packages.declaration("within A; encapsulated partial package E end E;");
        assertTrue(encapsulated.encapsulated);
        assertEquals("A.E", encapsulated.qualifiedName());
        assertFalse(Packages.declaration("within A; package P end P;").encapsulated);
        assertEquals("'my lib'", Packages.declaration("package 'my lib' end 'my lib';").qualifiedName());
        assertNull(Packages.declaration("model M end M;"));
        assertNull(Packages.declaration("within A"));
        assertNull(Packages.declaration(""));
    }

    @Test
    void findsRootsThroughPackageFoldersOnly() throws IOException {
        Path lib = tmp.resolve("Lib");
        packageFile(lib, "", "Lib");
        packageFile(lib.resolve("Sub"), "Lib", "Sub");
        packageFile(lib.resolve("data").resolve("Inner"), "Lib.data", "Inner");
        Files.createDirectories(lib.resolve("Sub").resolve("resources"));

        assertEquals(lib, Packages.root(lib));
        assertEquals(lib, Packages.root(lib.resolve("Sub")));
        assertNull(Packages.root(lib.resolve("Sub").resolve("resources")), "not a package folder");
        assertNull(Packages.root(tmp));
        // data is no package, so Inner is a root of its own, and not one of Lib's folders.
        assertEquals(lib.resolve("data").resolve("Inner"), Packages.root(lib.resolve("data").resolve("Inner")));
        assertEquals(List.of(lib, lib.resolve("Sub")), Packages.packageFolders(lib));
        assertEquals(lib, Packages.rootOfDocument(Packages.uri(lib.resolve("Sub").resolve("R.crml"))));
        assertNull(Packages.rootOfDocument("untitled:Untitled-1"));
    }

    @Test
    void namesAPackageByItsDeclarationElseByItsFolders() throws IOException {
        Path lib = tmp.resolve("Lib");
        packageFile(lib, null, "Lib");
        packageFile(lib.resolve("Sub"), "Lib", "Sub");
        write(lib.resolve("Sub").resolve("Deep").resolve(Packages.PACKAGE_FILE), "this is not Modelica");
        assertEquals("Lib", Packages.qualifiedName(lib));
        assertEquals("Lib.Sub", Packages.qualifiedName(lib.resolve("Sub")));
        assertEquals("Lib.Sub.Deep", Packages.qualifiedName(lib.resolve("Sub").resolve("Deep")));
    }

    @Test
    void outsidePackagesTheSettingPlacesTheClass() {
        Translations.Placement placement = Translations.place(tmp, " Requirements ", "Speed", "Speed");
        assertEquals("Requirements", placement.within);
        assertNull(placement.refusal);
        assertNull(placement.runtimeLibraryFolder);
        assertEquals("package X", placement.runtimeLibrary("package X"));
        assertEquals("", Translations.place(null, null, "Speed", "Speed").within);
    }

    @Test
    void inAPackageThePackagePlacesTheClassAndTheRuntimeLibraryGoesToTheRoot() throws IOException {
        Path lib = tmp.resolve("Lib");
        packageFile(lib, "", "Lib");
        packageFile(lib.resolve("Sub"), "Lib", "Sub");
        Translations.Placement placement = Translations.place(lib.resolve("Sub"), "", "Speed", "Speed");
        assertNull(placement.refusal);
        assertEquals("Lib.Sub", placement.within);
        assertEquals(lib, placement.runtimeLibraryFolder);
        assertEquals("within Lib;\npackage X", placement.runtimeLibrary("package X"));
        assertEquals(List.of(), placement.notes);
    }

    @Test
    void thePackageWinsOverTheSetting() throws IOException {
        packageFile(tmp.resolve("Lib"), "", "Lib");
        Translations.Placement placement = Translations.place(tmp.resolve("Lib"), "Requirements", "Speed", "Speed");
        assertEquals("Lib", placement.within);
        assertEquals(List.of("crml.translation.within is Requirements, but Speed.mo is written into package Lib, so it is placed in Lib."),
            placement.notes);
    }

    @Test
    void refusesAModelNamedOtherwiseThanItsFileInAPackage() throws IOException {
        packageFile(tmp.resolve("Lib"), "", "Lib");
        assertEquals("In package Lib, Speeds.mo must define the class Speeds, but the model is Speed: rename the file or the model.",
            Translations.place(tmp.resolve("Lib"), "", "Speed", "Speeds").refusal);
        assertTrue(Translations.place(tmp.resolve("Lib"), "", "Speed", null).refusal.contains("named like the file"));
        assertNull(Translations.place(tmp, "", "Speed", "Speeds").refusal, "outside packages, names may differ");
    }

    @Test
    void anEncapsulatedPackageKeepsTheRuntimeLibraryNextToTheModel() throws IOException {
        Path lib = tmp.resolve("Lib");
        packageFile(lib, "", "Lib");
        write(lib.resolve("Sub").resolve(Packages.PACKAGE_FILE), "within Lib;\nencapsulated package Sub\nend Sub;\n");
        packageFile(lib.resolve("Sub").resolve("Deep"), "Lib.Sub", "Deep");
        Translations.Placement placement = Translations.place(lib.resolve("Sub").resolve("Deep"), "", "Speed", "Speed");
        assertEquals("Lib.Sub.Deep", placement.within);
        assertEquals(lib.resolve("Sub").resolve("Deep"), placement.runtimeLibraryFolder);
        assertEquals("within Lib.Sub.Deep;\npackage X", placement.runtimeLibrary("package X"));
        // An encapsulated root does not matter: the library is a member of it.
        write(lib.resolve(Packages.PACKAGE_FILE), "within;\nencapsulated package Lib\nend Lib;\n");
        packageFile(lib.resolve("Sub"), "Lib", "Sub");
        assertEquals(lib, Translations.place(lib.resolve("Sub"), "", "Speed", "Speed").runtimeLibraryFolder);
    }
}
