package org.openmodelica.crml.lsp.analysis;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.eclipse.lsp4j.FileChangeType;
import org.eclipse.lsp4j.FileEvent;
import org.openmodelica.crml.lsp.packages.Packages;

/**
 * The analysis groups of the documents: one per root package folder, with
 * the CRML files of the package; and the default group, of the documents in
 * no package, with the loose files of the workspace folders (the CRML files
 * in no package). Names are looked up in the document's group only, so two
 * packages may declare the same library. The bundled libraries are in every
 * group.
 *
 * <p>A package group is made when a document of it is first asked about, and
 * dropped when no open document is in it any more. Not thread-safe: the
 * server analyses on a single thread.
 */
public final class Groups {
    private final Map<Path, Analyzer> packages = new HashMap<>();
    private Analyzer fallback;
    /** The workspace folders, whose loose files the default group reads. */
    private List<Path> workspaceFolders = new ArrayList<>();

    /**
     * Sets the workspace folders. The default group is made again when next
     * asked for, with the loose files of these.
     *
     * @param open the open documents
     * @return the open documents of the default group, to analyse again
     */
    public Set<String> workspaceFolders(Collection<Path> folders, Collection<String> open) {
        List<Path> normalized = new ArrayList<>();
        for (Path folder : folders) {
            Path absolute = folder.toAbsolutePath().normalize();
            if (!normalized.contains(absolute)) normalized.add(absolute);
        }
        if (normalized.equals(workspaceFolders)) return new LinkedHashSet<>();
        workspaceFolders = normalized;
        fallback = null;
        Set<String> again = new LinkedHashSet<>();
        for (String uri : open) {
            if (!Analyzer.isLibrary(uri) && Packages.rootOfDocument(uri) == null) again.add(uri);
        }
        return again;
    }

    /** The group of a document, made if needed. A bundled library is answered by the default group. */
    public Analyzer of(String uri) {
        Path root = Analyzer.isLibrary(uri) ? null : Packages.rootOfDocument(uri);
        if (root == null) return fallback();
        return packages.computeIfAbsent(root, Analyzer::new);
    }

    /** The group a document is in, if it is made; else null. */
    private Analyzer existing(String uri) {
        Path root = Analyzer.isLibrary(uri) ? null : Packages.rootOfDocument(uri);
        return root == null ? fallback : packages.get(root);
    }

    private Analyzer fallback() {
        if (fallback == null) fallback = Analyzer.loose(workspaceFolders);
        return fallback;
    }

    /**
     * Forgets a closed document, and its package group if no open document is
     * in it any more.
     *
     * @param open the documents still open
     */
    public void close(String uri, Collection<String> open) {
        Analyzer group = existing(uri);
        if (group == null) return;
        group.close(uri);
        Path root = group.root();
        if (root != null && open.stream().noneMatch(other -> root.equals(Packages.rootOfDocument(other)))) {
            packages.remove(root);
        }
    }

    /**
     * Takes changes of files on disk: of a {@code package.mo}, which may move
     * documents and files to another group, and of CRML files, which their
     * group reads again unless they are open.
     *
     * @param open the open documents, whose text is the editor's
     * @return the open documents to analyse again
     */
    public Set<String> filesChanged(List<FileEvent> events, Collection<String> open) {
        Set<String> again = new LinkedHashSet<>();
        boolean regroup = events.stream().anyMatch(event -> event.getType() != FileChangeType.Changed
            && Packages.PACKAGE_FILE.equals(fileName(event.getUri())));
        if (regroup) {
            // A package appeared or went: every group may have other files
            // now, the default group too. All are made again when next asked for.
            packages.clear();
            fallback = null;
            for (String uri : open) {
                if (!Analyzer.isLibrary(uri)) again.add(uri);
            }
            return again;
        }

        Set<Path> openFiles = new HashSet<>();
        for (String uri : open) openFiles.add(Packages.path(uri));
        Set<Analyzer> changed = new HashSet<>();
        for (FileEvent event : events) {
            Path file = Packages.path(event.getUri());
            if (file == null || openFiles.contains(file)) continue;
            List<Analyzer> groups = new ArrayList<>(packages.values());
            if (fallback != null) groups.add(fallback);
            for (Analyzer group : groups) {
                if (group.inGroup(file) && group.fileChanged(file)) changed.add(group);
            }
        }
        for (String uri : open) {
            if (!Analyzer.isLibrary(uri) && changed.contains(existing(uri))) again.add(uri);
        }
        return again;
    }

    /** The package groups made; for tests. */
    Set<Path> roots() {
        return packages.keySet();
    }

    private static String fileName(String uri) {
        Path file = Packages.path(uri);
        return file == null || file.getFileName() == null ? null : Objects.toString(file.getFileName());
    }
}
