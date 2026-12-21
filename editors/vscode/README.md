# CRML for Visual Studio Code

Language support for CRML, the Common Requirement Modeling Language.

## Features

- **Highlighting** in the style of the CRML publications: keywords, built-in
  types, user-defined operators such as `'during'`, strings and comments. It
  works as soon as a file opens, without the language server.
- **Errors** as you type: syntax errors on the offending token, and problems
  found while building the model, such as names that cannot be resolved and
  operator calls that no operator in scope matches.
- **Hover** information: the declared type and documentation of a variable,
  the signature and documentation of the operator a call resolves to, and the
  type the compiler infers for an expression, such as `Boolean` or `Real {}`.
- **Go to Definition** (`F12`, `Ctrl+Click`) of what a name refers to: a
  variable, each segment of a path such as `p1.inlet.open`, a class or type,
  the type a type is based on, a superclass, the member a constructor binds
  (`cav` in `new Pump (cav is false)`), the operator a call resolves to (at
  any of its keywords), and the library or model in `… union`. The
  declaration can be in the file, another file the model sees (see
  *Libraries*) or a library bundled with the language server, which then
  opens read-only. Built-in types and
  operators have no declaration to go to.
- **Outline** of models, classes, types, variables, operators and templates,
  also in the breadcrumbs and through *Go to Symbol in Editor* (`Ctrl+Shift+O`).
- **Completion** with `Ctrl+Space`: what can be written at the cursor, also
  while the model is incomplete.
  - Operators in scope, from the model and the libraries it uses, inserted
    with a tab stop for each operand: `'during' b` inserts `'during' ${1:b}`.
    Where a value starts, operators that take an operand on their left come
    first; after a value, they continue it.
  - Variables, the Boolean values (`true`, `false`, `undecided`,
    `undefined`), classes, built-in forms such as `if … then … else …`, and
    the keywords the grammar allows.
  - The punctuation the grammar expects next, where it fits: `;` to end an
    element, `}` `]` `)` `,` to close or go on, `{` to open the body of a
    model or class (inserting `{ … };`), `{}` for a set after a type, and
    `[` `(` to open. After `Operator`, `[` inserts the rest of the operator,
    and `f is Operator` the rest of a named one.
  - After `model`, `library` or `package`: the name of the file, with the
    body (`Name is { … };`).
  - Right after a whole name, e.g. `class MyClass|`: what follows it
    (` is`, ` =`), inserted after a space; the name stays.
  - After `model M is` or `X union`: the libraries and models to depend on,
    inserted with their `union`.
  - In the header of an operator, as soon as `[`, `(` or `,` is typed where
    a type follows (`Operator [`, `(Boolean a,`): the types. Elsewhere these
    characters ask for nothing.
  - In the header of an operator or template: a new quoted keyword
    (`'keyword'`, to rename), `=` once the header has a parameter or keyword,
    and the types, which insert a parameter (`Boolean name`). `=` is also
    offered wherever `is` is, and completion continues with the value.
  - After the dot of a path, as soon as it is typed (`p1.`, `p1.inlet.`): the
    members of the class the path reaches, inherited ones included, and
    `element` where the path is a set. Once the whole name of an object is
    typed (`p1`, `p1.inlet`), its members are proposed with it too
    (`p1.cav`, `p1.inlet`), so the path goes on without typing the dot.
  - Templates, to fill in with `Tab`, where a whole construct can be written
    and nothing follows on the line:
    - `model` and `library`: `model Name is { … };`, named after the file;
    - `class`: `class Name is { … };`;
    - a type where a declaration starts, in a model, library or class:
      `Boolean name is value;`, and for a class `Pump name is new Pump;`.
      Where only a type is written, as in `Operator [ … ]`, the type alone;
    - `Operator`: `Operator [ Real ] 'keyword' Real x = value;`, with the
      result type, a keyword, a parameter and the value. Each type is picked
      from the built-in types (`Real`, `Integer`, `Clock`, … `Boolean`), or
      typed over. Where an element starts, `Operator …` writes the named
      form, `Operator f is Operator [ … ] … = value;`; after
      `Operator f is`, `Operator` completes it;
    - `Template`: `Template 'keyword' x = value;`, an operator from Booleans
      to a Boolean. A template has no name, and no types are written.
  - The order: first what comes from the code (its values, members,
    classes, operators, dependencies), then the constructs of the language
    inserted whole (templates, `if … then … else …`), then its words
    (keywords, built-in values and functions), then the tokens of the grammar
    (`;`, `=`, brackets). Within each, what has the type being defined comes
    first, operators that continue a value lead the code's, and the model's
    own come before those of libraries. In a library, where an element
    starts, `Operator`, `Operator …`, `Template` and `class` come before all
    of these. Once part of a word is typed, how well an item matches it
    comes first.
  - Details show the type and the library; the documentation shows the
    declaration and the comment above it.

  Suggestions do not pop up while typing, but after the dot of a path; ask
  for them with `Ctrl+Space`.
- **Translate to Modelica**: the ▷ button of the editor title, *Translate to
  Modelica* above `model … is`, the context menus of the editor and of `.crml`
  files in the Explorer (also for several selected files), or *CRML: Translate
  to Modelica* in the command palette. Libraries and packages, which do not
  translate, do not offer it: a file that starts with `library` or
  `package` (after comments) is left out of these menus, as edited if it is
  open, else as it is on disk.
  - `Name.crml` is translated as the CRML compiler's command line does, but
    with the bundled libraries and the files the model sees in scope, and
    with unsaved changes. `Name.mo` is written next to it, or to
    `crml.translation.outputFolder`, and opens beside the model.
  - If that folder holds a `package.mo`, the class is placed in that
    Modelica package: its `within` clause names the package, whatever
    `crml.translation.within` says. The model must then be named like its
    file, as Modelica requires.
  - `CRMLtoModelica.mo`, the Modelica library the generated code uses, is
    written to the same folder, unless the same version is already there.
    Inside a package, it goes to the root package instead, once, with a
    `within` clause naming it.
  - Only a model without errors is translated. What could not be translated
    is listed in *Problems*: elements of the model on the element; operators
    of a library it uses, which are translated too, as warnings on its name.
- **Export externals**: *Export Externals* in the context menus of the
  editor and of `.crml` files in the Explorer (also for several selected
  files), or *CRML: Export Externals* in the command palette.
  - Writes `Name_externals.json`, the file OMEdit's bindings editor reads:
    the classes with their external variables and requirements, and the
    external variables, external sets (with their size parameter), instances
    and requirements of the model. It is the file the CRML compiler's command
    line writes with `--externals-json`, byte for byte.
  - It goes where the translation writes `Name.mo`: next to the CRML file, or
    to `crml.translation.outputFolder`, and opens beside it.
  - A model or a library without errors can be exported; unsaved changes
    are included.
- Comment toggling, bracket matching and auto-closing pairs.

## Libraries

The language server comes with the ETL and FORM-L libraries, so a model can use
them with `ETL union` or `FORML union`. These are simplified copies that the
current grammar accepts; the differences are listed at the top of each file
(`server/src/main/resources/org/openmodelica/crml/lsp/analysis/libraries` in the
[crml-lsp repository](https://github.com/PELAB-LiU/crml-lsp)).
Note that FORM-L declares itself `FORML`, not `FORM_L`.

Other files are seen as well, depending on where the model is:

- **In a Modelica package**, a folder with a `package.mo`: every `.crml` file
  of the package, open or not. That includes the files in its subpackages, the
  subfolders that have a `package.mo` too. Unsaved changes of open files count.
  Files of other packages are not seen, so two packages may each have a
  library of the same name. Changes on disk, and `package.mo` files that
  appear or go, are followed.
- **In no package**: every `.crml` file of the workspace folders that is in
  no package, open or not, in any subfolder. Hidden folders (such as `.git`)
  and `node_modules` are skipped. Files in packages are not seen. Changes on
  disk, `package.mo` files that appear or go, and workspace folders that are
  added or removed are followed. A file opened without a folder sees only
  the other open files in no package.

## Requirements

Everything except highlighting comes from the CRML language server, which runs
on Java 11 or later.

- The platform-specific packages of this extension include a Java runtime and
  need nothing else.
- The universal package uses the Java set in `crml.java.home`, or else the one
  in `JAVA_HOME`, or else `java` on the `PATH`.

If no suitable Java is found, highlighting keeps working, and the
*CRML Language Server* output channel says what was tried.

## Settings

| Setting | Description |
|---|---|
| `crml.java.home` | Folder of the Java 11+ installation to run the language server with. |
| `crml.trace.server` | Logs the messages between VS Code and the language server: `off`, `messages` or `verbose`. |
| `crml.translation.outputFolder` | Folder the Modelica files are written to. Empty: next to the CRML file; a relative path is taken from the workspace folder. |
| `crml.translation.within` | Package the generated Modelica classes are placed in, as their `within` clause. Empty: the top level. Ignored when the output folder holds a `package.mo`. |

The command *CRML: Restart Language Server* restarts the server, for example
after changing `crml.java.home`.

## License

OSMC Public License 1.8; see `OSMC-License.txt`. Third-party components are
listed in `THIRD-PARTY-NOTICES.md`.
