package org.openmodelica.crml.lsp.packages;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Modelica packages on disk, as CRML files beside them use them: a folder
 * that directly contains a {@code package.mo} is a package folder. Generated
 * Modelica written into one is placed in that package, and the CRML files of
 * one root package are analysed together, apart from those of other packages.
 *
 * <p>A CRML file whose folder is no package folder is a loose file: the
 * loose files of the workspace folders are analysed together, as one group.
 *
 * <p>Read from disk on every call: a few file checks per request, and nothing
 * to forget when a {@code package.mo} appears or goes.
 */
public final class Packages {
    public static final String PACKAGE_FILE = "package.mo";
    public static final String CRML_EXTENSION = ".crml";

    private Packages() {
    }

    /** What a {@code package.mo} declares. */
    public static final class Declaration {
        /** The enclosing package, from the 'within' clause; empty for the top level. */
        final String within;
        final String name;
        public final boolean encapsulated;

        Declaration(String within, String name, boolean encapsulated) {
            this.within = within;
            this.name = name;
            this.encapsulated = encapsulated;
        }

        String qualifiedName() {
            return within.isEmpty() ? name : within + "." + name;
        }
    }

    /** The file of a {@code file:} URI; null for other schemes or a URI that names no file. */
    public static Path path(String uri) {
        if (uri == null || !uri.regionMatches(true, 0, "file:", 0, 5)) return null;
        try {
            return Paths.get(new java.net.URI(uri)).toAbsolutePath().normalize();
        } catch (Exception e) {
            return null;
        }
    }

    /** The URI the server gives a file it reads from disk itself. */
    public static String uri(Path file) {
        return file.toUri().toString();
    }

    public static boolean isPackage(Path folder) {
        return folder != null && Files.isRegularFile(folder.resolve(PACKAGE_FILE));
    }

    /**
     * The root package folder of {@code folder}: walking upwards while each
     * folder is a package folder, the last one; null if {@code folder} is
     * not a package folder.
     */
    public static Path root(Path folder) {
        if (!isPackage(folder)) return null;
        Path root = folder;
        while (isPackage(root.getParent())) root = root.getParent();
        return root;
    }

    /** The root package folder of the folder of a document; null if there is none, or it is no file. */
    public static Path rootOfDocument(String uri) {
        Path file = path(uri);
        return file == null ? null : root(file.getParent());
    }

    /**
     * The package folders of a root package: the root, and below it every
     * folder reached through package folders only, in a stable order.
     */
    public static List<Path> packageFolders(Path root) {
        List<Path> folders = new ArrayList<>();
        collect(root, folders);
        return folders;
    }

    private static void collect(Path folder, List<Path> folders) {
        if (!isPackage(folder)) return;
        folders.add(folder);
        List<Path> children = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(folder, Files::isDirectory)) {
            for (Path child : entries) children.add(child);
        } catch (IOException e) {
            System.err.println("Cannot list " + folder + ": " + e);
            return;
        }
        children.sort(null);
        for (Path child : children) collect(child, folders);
    }

    /** The {@code .crml} files directly in a folder, in file-name order. */
    public static List<Path> crmlFiles(Path folder) {
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(folder,
                p -> p.getFileName().toString().endsWith(CRML_EXTENSION) && Files.isRegularFile(p))) {
            for (Path file : entries) files.add(file);
        } catch (IOException e) {
            System.err.println("Cannot list " + folder + ": " + e);
        }
        files.sort(null);
        return files;
    }

    /** The most loose files read from the workspace folders: a workspace may be a whole disk. */
    public static final int MAX_LOOSE_FILES = 2000;

    /**
     * The loose CRML files under the workspace folders, in any depth: those
     * in no package folder, in a stable order. Hidden folders (.git, .vscode)
     * and node_modules are skipped; at most {@link #MAX_LOOSE_FILES}.
     */
    public static List<Path> looseFiles(Collection<Path> workspaceFolders) {
        List<Path> files = new ArrayList<>();
        for (Path workspaceFolder : workspaceFolders) {
            if (!Files.isDirectory(workspaceFolder)) continue;
            try {
                Files.walkFileTree(workspaceFolder, new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path folder, BasicFileAttributes attributes) {
                        if (!folder.equals(workspaceFolder) && skipped(folder)) return FileVisitResult.SKIP_SUBTREE;
                        return files.size() < MAX_LOOSE_FILES ? FileVisitResult.CONTINUE : FileVisitResult.TERMINATE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                        if (attributes.isRegularFile() && isCrml(file) && !isPackage(file.getParent())
                            && !files.contains(file)) {
                            files.add(file.toAbsolutePath().normalize());
                        }
                        return files.size() < MAX_LOOSE_FILES ? FileVisitResult.CONTINUE : FileVisitResult.TERMINATE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException e) {
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException e) {
                System.err.println("Cannot list " + workspaceFolder + ": " + e);
            }
        }
        if (files.size() >= MAX_LOOSE_FILES) {
            System.err.println("More than " + MAX_LOOSE_FILES + " CRML files outside packages in " + workspaceFolders
                + "; reading the first " + MAX_LOOSE_FILES);
        }
        files.sort(null);
        return files;
    }

    /**
     * True if {@code file} is a loose CRML file of the workspace folders, as
     * {@link #looseFiles} finds them, whether it exists or not.
     */
    public static boolean isLoose(Path file, Collection<Path> workspaceFolders) {
        if (file == null || !isCrml(file) || isPackage(file.getParent())) return false;
        for (Path workspaceFolder : workspaceFolders) {
            if (!file.startsWith(workspaceFolder) || file.equals(workspaceFolder)) continue;
            boolean seen = true;
            for (Path folder = file.getParent(); seen && !folder.equals(workspaceFolder); folder = folder.getParent()) {
                if (skipped(folder)) seen = false;
            }
            if (seen) return true;
        }
        return false;
    }

    private static boolean isCrml(Path file) {
        return file.getFileName() != null && file.getFileName().toString().endsWith(CRML_EXTENSION);
    }

    /** True for a folder no CRML file is looked for in: a hidden one, node_modules. */
    private static boolean skipped(Path folder) {
        String name = folder.getFileName() == null ? "" : folder.getFileName().toString();
        return name.startsWith(".") || "node_modules".equals(name);
    }

    /**
     * The qualified name of a package folder: what its {@code package.mo}
     * declares; if that cannot be read, its parent package's name, if the
     * parent is a package folder, then the folder's name.
     */
    public static String qualifiedName(Path folder) {
        Declaration declaration = declaration(folder);
        if (declaration != null) {
            String byFolders = namedByFolders(folder);
            if (!declaration.qualifiedName().equals(byFolders)) {
                System.err.println(folder.resolve(PACKAGE_FILE) + " declares " + declaration.qualifiedName()
                    + ", but its folders name it " + byFolders + "; using " + declaration.qualifiedName());
            }
            return declaration.qualifiedName();
        }
        System.err.println("Cannot read the package declaration of " + folder.resolve(PACKAGE_FILE)
            + "; naming it after its folders");
        return namedByFolders(folder);
    }

    private static String namedByFolders(Path folder) {
        String name = folder.getFileName() == null ? "" : folder.getFileName().toString();
        Path parent = folder.getParent();
        return isPackage(parent) ? qualifiedName(parent) + "." + name : name;
    }

    /** What the {@code package.mo} of a folder declares; null if it cannot be read. */
    public static Declaration declaration(Path folder) {
        try {
            return declaration(new String(Files.readAllBytes(folder.resolve(PACKAGE_FILE)), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Reads the start of a {@code package.mo}: an optional
     * {@code within [name];}, then {@code [encapsulated] [partial] package
     * name}. Comments are skipped. Null if the text does not start so.
     */
    static Declaration declaration(String text) {
        Tokens tokens = new Tokens(text);
        String token = tokens.next();
        String within = "";
        if ("within".equals(token)) {
            token = tokens.next();
            if (!";".equals(token)) {
                StringBuilder name = new StringBuilder();
                while (token != null && !";".equals(token)) {
                    name.append(token);
                    token = tokens.next();
                }
                if (token == null) return null;
                within = name.toString();
            }
            token = tokens.next();
        }
        boolean encapsulated = false;
        while ("encapsulated".equals(token) || "partial".equals(token)) {
            if ("encapsulated".equals(token)) encapsulated = true;
            token = tokens.next();
        }
        if (!"package".equals(token)) return null;
        String name = tokens.next();
        if (name == null || !isIdentifier(name)) return null;
        return new Declaration(within, name, encapsulated);
    }

    private static boolean isIdentifier(String token) {
        return token.startsWith("'") || Character.isLetter(token.charAt(0)) || token.charAt(0) == '_';
    }

    /** Modelica tokens enough for a class header: identifiers (quoted too), '.', ';', other characters one by one. */
    private static final class Tokens {
        private final String text;
        private int at;

        Tokens(String text) {
            this.text = text.startsWith("﻿") ? text.substring(1) : text;
        }

        String next() {
            skip();
            if (at >= text.length()) return null;
            char c = text.charAt(at);
            int start = at;
            if (c == '\'') {
                at++;
                while (at < text.length() && text.charAt(at) != '\'') {
                    if (text.charAt(at) == '\\') at++;
                    at++;
                }
                at = Math.min(at + 1, text.length());
            } else if (Character.isLetter(c) || c == '_') {
                while (at < text.length() && (Character.isLetterOrDigit(text.charAt(at)) || text.charAt(at) == '_')) at++;
            } else {
                at++;
            }
            return text.substring(start, at);
        }

        private void skip() {
            while (at < text.length()) {
                if (Character.isWhitespace(text.charAt(at))) {
                    at++;
                } else if (text.startsWith("//", at)) {
                    int end = text.indexOf('\n', at);
                    at = end < 0 ? text.length() : end + 1;
                } else if (text.startsWith("/*", at)) {
                    int end = text.indexOf("*/", at + 2);
                    at = end < 0 ? text.length() : end + 2;
                } else {
                    return;
                }
            }
        }
    }
}
