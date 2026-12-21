# Modelica packages in the CRML workspace

*Design of crml-lsp and its VS Code client. The decisions in section 5 were
accepted on 2026-12-15, and D7 was changed to the whole-package option.
Implemented on branch v0.0.4; section 6 lists what is not done.*

## Summary

Both features follow one rule: **a folder that contains a `package.mo` is a
Modelica package**, and the language server reads its name from that file.

- **A. Translation.** Generated code written into a package folder gets that
  package as its `within` clause, with no setting needed.
- **B. Package groups.** Every root package folder gets its own analysis
  workspace, which holds every CRML file of the package, open or not. Files
  in different packages do not see each other's names.

| | Before | Now |
|---|---|---|
| `within` of `Name.mo` | `crml.translation.within`, else top level | The package of the folder `Name.mo` is written to, else the setting, else top level |
| `CRMLtoModelica.mo` | Next to `Name.mo`, top level | Inside a package: once in the root package, with a `within` clause (A.4) |
| What a model sees | The bundled libraries and every open document | The bundled libraries and every CRML file of its package, open or not. Outside packages: every CRML file in no package of the workspace folders, open or not (B.5). |
| A dependency that is not open | `MISSING_DEPENDENCY`, so translation refuses | Found, if it is in the model's package |
| Two files declaring `L` | `AMBIGUOUS_DEPENDENCY` in their dependents | The same, but only if both files are in one group |
| A file of a package changed on disk, `package.mo` created or deleted | Not noticed | The server reads it again, or regroups, and re-analyses the open documents affected |

## 1. Why

1. **Output in a package folder was invalid.** Modelica requires a file
   inside a package folder to name that package in its `within` clause. With
   the default empty setting, `Name.mo` written next to a `package.mo` said
   `within ;`.
2. **Names were global across the open documents.** Two projects open in one
   window that both declared `library Requirements` made every dependent of
   `Requirements` ambiguous.
3. **Dependencies had to be open.** The server never read files from disk, so
   a model whose library was not open got `MISSING_DEPENDENCY`, and the editor
   refused to translate it.

## 2. Definitions

- **Package folder**: a folder that directly contains a file named
  `package.mo`.
- **Package declaration**: read from `package.mo`. Comments and a byte-order
  mark are skipped, then an optional `within W;` is read, then
  `[encapsulated] [partial] package N`. The **qualified name** is `W.N`, or
  `N` if `W` is missing or empty.
  - If the declaration cannot be read, the qualified name comes from the
    folders: the parent's qualified name if the parent is a package folder,
    then the folder's name.
  - If the declared name and the folder chain disagree, the declaration wins.
    Both cases are logged to the server's output.
- **Root package folder** of a folder: walk upwards from it while each folder
  is a package folder. The last folder reached is the root. A folder that is
  not a package folder has no root.
- **The package's files**: the `.crml` files directly in the root package
  folder, or in a folder below it that is reached through package folders
  only (D1).
- Only `file:` URIs are examined. Untitled documents and other schemes are in
  no package.
- The server reads all of this from disk on every request, with no cache. That
  costs a few file checks per request and leaves nothing to clear when a
  `package.mo` changes.

## A. Translation: `within` from `package.mo`

### A.1 Rule

The package is the one of the **output folder**, where `Name.mo` is written
(D2). By default, that is the folder of the CRML file.

1. If the output folder is a package folder, `within` is its qualified name
   (D3). If `crml.translation.within` is set and names another package, the
   outcome notes it.
2. Otherwise, `crml.translation.within` applies if it is set.
3. Otherwise, the top level (`within ;`).

A client that does not send the output folder gets rules 2 and 3 only, as
before.

### A.2 File name in a package

In a package folder, `Speed.mo` must define the class `Speed`. If the model
has another name, the translation is refused (D4): "In package `P`,
`Speed.mo` must define the class `Speed`, but the model is `SpeedReq`: rename
the file or the model."

### A.3 `package.order`

The language server ignores `package.order` (D6). It neither reads nor
edits it. The file is optional, and only fixes the order of a package's
classes. If a package has one that does not list a generated class,
OpenModelica 1.27.2 still loads the class, but warns and puts it last.
Keeping the file up to date is the user's job.

### A.4 The runtime library inside a package

`CRMLtoModelica.mo` goes once into the root package folder, with
`within <root>;` (D5). Generated code refers to `CRMLtoModelica.…`, and
Modelica finds it by looking outwards from the model through the enclosing
packages. If a package between the output folder and the root (the root
excluded) is `encapsulated`, lookup stops there. The library then goes next
to the model instead, with `within <package>;`.

The client writes the file only if it is missing or its text differs, as
before. A different `within` line counts as a difference.

### A.5 Protocol of `crml/translate`

- `Params.outputFolder` (new): the URI of the folder the client writes to.
  `Params.within` is the setting, used only by rule 2.
- `Result.within` (new): the package of the `within` clause used; empty for
  the top level.
- `Result.runtimeLibrary`: now carries its `within` line inside a package.
- `Result.runtimeLibraryFolder` (new): where to write it, as a URI. Absent for
  the output folder.
- `Result.notes` (new): what the user should know about where the files
  went, such as the package overriding `crml.translation.within`.
  The VS Code client shows the notes as a warning and logs them.

## B. Package groups

### B.1 Groups

- Every document belongs to exactly one group. That group is the root package
  folder of the document's folder, if there is one. Otherwise it is the
  **default group**: bundled libraries, the loose files of the workspace
  folders (B.5), and the open documents in no package.
- Groups are keyed by folder path, not by package name, so two checkouts of
  the same library are two groups.
- Each group is one `Analyzer`, with its own `CrmlWorkspace` and its own copy
  of the bundled libraries. The bundled-library documents (`crml-library:`)
  are answered by the default group.
- A package group is made when a document of it is first asked about. It is
  dropped when no open document is in it any more, including after the
  translation of a file that is not open.
- Diagnostics, hover, completion, go-to-definition and translation each see
  only the document's group.
- Requests resolve only the document and its dependencies
  (`CrmlWorkspace.resolve(uri)`), never the whole group.

### B.2 Members: the whole package (D7)

- When a package group is made, it loads every file of the package from disk.
- An open document's text replaces its file's text. When the document is
  closed, the group goes back to the text on disk. A document that is not a
  file of the package is removed when it is closed.
- A file is loaded once, however its URI is spelled. VS Code writes
  `file:///c%3A/…` where Java writes `file:///C:/…`. The group maps each file
  to the URI it was loaded under, and replaces that entry when the client
  sends another spelling.
- Problems of files that are not open are not published. Their dependents
  report `BROKEN_DEPENDENCY` and name the file.

### B.3 Visibility between groups (D8)

There is none: only the bundled libraries are shared. A model in package `A`
that depends on a library of package `B` gets `MISSING_DEPENDENCY`, even if
the library is open.

### B.4 Changes on disk

After `initialized`, if the client supports dynamic registration, the server
asks it to watch `**/package.mo` and `**/*.crml`.

- **A `package.mo` is created or deleted.** The server drops every group,
  the default group too, since loose files may now be in a package or out
  of one. Every open document is analysed again, which makes its group again.
- **A `package.mo` changes.** Nothing happens: the name is read at
  translation time.
- **A CRML file that is not open is created, changed or deleted.** Each
  package group the file belongs to reads it again or forgets it. The open
  documents of those groups are analysed again. Events for open documents are
  ignored, because the editor's text wins.

### B.5 Consistency with the compiler

The compiler's command line knows nothing about `package.mo`: it uses one
workspace per file plus `--library-path`, which is not recursive. A model can
therefore resolve in the editor and not on the command line. To get the same
result, pass every package folder of the package as `--library-path`.

## 3. Components

| Component | Role |
|---|---|
| `Packages` (new) | Package folders, roots, the package's folders and files, the header reader, URI ↔ path |
| `Groups` (new) | Maps a document to its group's `Analyzer`; makes and drops groups; takes file events |
| `Analyzer` | One per group. A package group loads its files from disk, puts open text over them, and goes back to disk on close. Uses `resolve(uri)` and `remove(uri)`. Translation applies `Translations.place`. |
| `Translations` | `place(..)`: the rule of A.1–A.4, and the new protocol fields |
| `CrmlTextDocumentService` | Routes each request through `Groups`; `filesChanged` re-analyses what `Groups` returns |
| `CrmlWorkspaceService` | Passes `didChangeWatchedFiles` on |
| `CrmlLanguageServer` | Registers the watchers in `initialized` |
| `translate.ts`, `translation.ts` | Send `outputFolder`; write the runtime library to `runtimeLibraryFolder`; show `notes` |

Two changes came from the compiler's `elephant` branch rather than this
feature. `Analyzer.close` uses `CrmlWorkspace.remove`, because
`RootIndex.remove` is no longer public. `LibrariesTest` checks
`getAnalysis()` and `isComplete()` instead of the removed `State`.

## 4. Tests

- `PackagesTest`: header reader cases; roots through package folders only;
  names from declarations and from folders; placement outside and inside
  packages; the package beating the setting; refusal of a mismatched name;
  an `encapsulated` package in between, and an encapsulated root.
- `PackageGroupsTest`:
  - Libraries of the package and its subpackages are seen unopened; libraries
    of other folders and of no package are not.
  - Two packages may declare the same library.
  - Open text replaces the file until the document is closed, and a file is
    loaded once under two URI spellings.
  - Files changing on disk, and changes to open files being ignored.
  - Regrouping when `package.mo` appears or goes, and dropping a group when its
    last document closes.
  - Translation into a package and outside one, and the name refusal.
  - Watcher registration, with and without client support.
- `translation.test.ts`: notes in the outcome message.

## 5. Decisions

| # | Question | Decided |
|---|---|---|
| D1 | Does a CRML file in a non-package subfolder of a package belong to it? | No |
| D2 | Is the package read from the output folder or the source folder? | The output folder |
| D3 | Does `package.mo` override `crml.translation.within`? | Yes; the setting applies outside packages |
| D4 | What if the model name differs from the file name inside a package? | Refuse, with the reason |
| D5 | Where does `CRMLtoModelica.mo` go inside a package? | The root package, with `within <root>;` (next to the model if a package between is encapsulated) |
| D6 | What about a `package.order` that does not list the class? | Ignore `package.order` entirely; the user maintains it |
| D7 | Is a group its open documents, or every file in the package? | **Every file in the package**, open text over disk text |
| D8 | Can groups see each other? | No, only the bundled libraries |

## 6. Not done

- **When an open document changes, the other open documents of its group are
  not analysed again**, as before. They are analysed the next time they change.
  Disk events and regrouping do re-analyse them.
- **Watching depends on the client.** VS Code watches only inside the
  workspace folders, so a package outside them is read once, when its group
  is made. A client without dynamic registration gets no updates from disk.
- **Deleting a whole folder** may only report the folder, not the
  `package.mo` inside it, depending on the client. The server does not
  regroup until the next `package.mo` event.
- **A large package** is parsed and built whole when its group is made. No
  limit is set; CRML packages are expected to hold tens of files.
- **Command-line parity** (B.5) is not addressed.

### B.5 Loose files: the default group

A CRML file whose folder is not a package folder is a **loose file**. The
default group reads the loose files of the workspace folders, as a package
group reads its package.

- **Workspace folders**: those the client names in `initialize`, else its
  `rootUri` (or `rootPath`) as older clients send. The server announces
  workspace folder support with change notifications, and follows
  `workspace/didChangeWorkspaceFolders`. With no folder (a single file
  opened), the default group has no loose files: only the open documents.
- **Which files**: every `.crml` file below a workspace folder, in any depth,
  whose own folder has no `package.mo`. A folder inside a package folder that
  is not a package folder itself (e.g. `resources/`) holds loose files.
  Hidden folders (`.git`, `.vscode`, …) and `node_modules` are skipped. At
  most `Packages.MAX_LOOSE_FILES` (2000) files are read; more are logged.
- **When**: the default group is made with these files when first asked
  for, and made again when the workspace folders change or a `package.mo`
  appears or goes. The open documents in no package are analysed again then.
- **Changes on disk** of loose files are read, as for a package group. An
  open file keeps the editor's text; a closed one goes back to the text on
  disk.
- **Names**: like in a package, two loose files that declare the same name
  make it `AMBIGUOUS_DEPENDENCY` for their dependents. Packages and loose
  files never see each other.
