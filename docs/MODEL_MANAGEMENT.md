# Model management in the CRML workspace

*Design proposal for the `:language` module of CRML and its editor clients
(crml-lsp, the compiler CLI, the browser demo). Nothing here is implemented yet.
It builds on `RELINKING.md` and `SCOPING_SPEC.md` in `submodules/language`, and
reverses one decision of `RELINKING.md` §2: dependents are no longer unlinked in
place. "Today" means the `elephant` branch of CRML.*

## Summary

**Rebuild what a change affects; never repair it in place.**

Three changes, each useful on its own:

1. **Text that did not change costs nothing.** `put(uri, text)` compares the
   text with the one the file was loaded from. If they are equal, nothing is
   invalidated.
2. **Removing a file has an API.** `remove(uri)` invalidates the files that
   depend on it.
3. **A dependent is always rebuilt** from the parse tree it keeps, never
   unlinked in place. Rebuilding is already the fallback today, so unlinking
   and its supporting code go.

References between text files only point from a file to its dependencies
(`RELINKING.md` §5, "The affected set is closed"). Rebuilding a changed file and
its transitive dependents therefore leaves no reference between text files
pointing at old objects. References **from outside** the text files, such as a
model built in code, are still cleared before anything is rebuilt, and
reported, as `RELINKING.md` §2 promises.

Four refactors follow and are justified separately (section 7): one `Analysis`
per resolution, a package-private `Pipeline` for the stages, dependency edges
in `RootIndex`, and resolving one file on demand.

| | Today | Proposed |
|---|---|---|
| The same text loaded again | Unloaded, parsed and built again, and every linked dependent is invalidated. The LSP does this on each diagnose, hover, completion and definition request. | `put` returns `changed() == false` and does nothing |
| Invalidating a dependent | `unlink()`, or `rebuild()` when it cannot be unlinked or unlinking fails halfway | `rebuild()`, always |
| References from outside the affected files | Cleared and reported in `Invalidation.cleared()` | Unchanged |
| Removing a file | No API: the LSP unloads by hand and dependents are not invalidated | `remove(uri)` |
| Whether a file is resolved, and how good it is | `State` (5 values) plus the `resolved` and `linked` flags | Resolved: `getAnalysis() != null`. Quality: `getParsed().syntax().hasErrors()` and `isComplete()`, as today |
| Diagnostics | Four lists (`reported`, `findings`, `getErrors()`, `getWarnings()`), changed by nine methods; translation adds its errors to library resources | Loading diagnostics plus one `Analysis` per resolution, replaced whole; translation returns its own diagnostics |

## 1. Why change

1. **The same text is processed again and again.** The LSP's `Analyzer` loads
   the document's text before every diagnose, hover, completion and definition
   request. `reload()` invalidates every linked dependent even when the text is
   identical, so each hover rebuilds or unlinks the files that depend on the
   document.
2. **Repairing in place needs a lot of dedicated code.** A dependent is put back
   into its built state: declarations are kept, expressions rebuilt, and
   references unset and queued again. This takes:
   - `unlink`, `canUnlink`, `relinkDeclarations` and `topLevelValues` in
     `CrmlResource`;
   - `rebuild(EObject)`, `canRebuild`, `relink` and the
     `DOMVisitor(SourceMap, EObject)` constructor in `DOMVisitor`;
   - `SourceMap.linkHosts`, and the `replaced` half of `clearReferencesInto` in
     `CrmlWorkspace`.

   Its one benefit is declaration identity: references to a dependent's
   declarations from models built in code survive a reload of its dependency
   (`RELINKING.md` §2). When unlinking fails halfway, the code already falls
   back to `CrmlResource.rebuild()`.
3. **Removing a file has no API.** The LSP's `close` calls
   `getIndex().remove`, `unload()` and removes the resource from the resource
   set by hand. Dependents are not invalidated.
4. **A file's state has no single owner.** The `State` enum mixes lifecycle
   (`NEW`, `BUILT`, `RESOLVED`) with quality (`SYNTAX_ERRORS`, `BUILD_FAILED`).
   Next to it are the `resolved` and `linked` flags and four diagnostic lists
   (`reported`, `findings`, `getErrors()`, `getWarnings()`). Nine methods
   change them: `build`, `report`, `markLinked`, `markResolved`, `unlink`,
   `rebuild`, `doUnload`, `setFindings` and `reportError`.
5. **Translation diagnostics stick to long-lived resources.**
   `OMCv2.translateModel` records translation errors on the resources of the
   objects they are about, library resources included. The LSP works around
   this by calling `Transformer` itself.
6. **`CrmlWorkspace` both coordinates and runs the stages** (934 lines). Tests
   reach the stages by subclassing the workspace (`InspectingWorkspace`).
7. **Dependents are found by a fixpoint scan** over all resources on every
   load (`linkedDependents`). The cost grows with the number of files times the
   depth of the dependencies, not with the size of the affected set.

Skipping dependents that were never linked is **not** a defect: it is
deliberate (`RELINKING.md` §5), so that loading a library path before the first
`resolve()` costs nothing. Those files still need resolving, so the next
`resolve()` records their findings anyway.

## 2. Components and their interactions

Clients call only `CrmlWorkspace`. The workspace:

- hands each text to the `CrmlResource` for its URI. The resource parses it
  and builds its DOM itself, as EMF resources do and as today;
- asks `RootIndex` which files declare a name, and which files depend on it;
- runs the stages through `Pipeline` and installs the resulting `Analysis` in
  each resource.

The thick arrow is the only place where model objects are destroyed or
installed: loading, unloading and `rebuild()` replace a file's DOM, and
`install` replaces its `Analysis`. The stages still link the DOM in place, as
today.

**Where text enters.** Text enters through `put(uri, text)`, or `load(Path)`,
which reads a file once. The resource keeps the text, its parse tree and its
header until the file is changed or removed. `rebuild()` builds the DOM again
from the kept parse tree, without parsing again.

```mermaid
flowchart TB
    subgraph clients["Clients"]
        LSP["crml-lsp<br/>Analyzer"]
        CLI["compiler CLI<br/>Job"]
        WEB["browser demo<br/>CrmlWeb"]
    end

    WS["CrmlWorkspace<br/>coordinator"]
    INV["Invalidation"]

    subgraph internal["Workspace internals (package-private)"]
        RI["RootIndex<br/>names, dependency edges"]
        PL["Pipeline<br/>stages"]
    end

    subgraph emf["ResourceSet (EMF)"]
        RS["CrmlResource<br/>one per URI: text, parse tree,<br/>header, DOM"]
        AN["Analysis"]
    end

    OMC["OMCv2<br/>translation"]

    LSP & CLI & WEB -- "put, remove,<br/>resolve(uri), resolve(), validate" --> WS
    WS -. "returns" .-> INV
    WS -- "add, remove, dependents,<br/>dependencies, reaches" --> RI
    WS -- "resolve(resources, index)" --> PL
    WS == "load, unload, rebuild,<br/>install(Analysis)" ==> RS
    PL -- "links the DOM of" --> RS
    PL -- "produces" --> AN
    RS -- "current" --> AN
    OMC -- "reads getRoot()" --> RS

    classDef new fill:#e2f0f1,stroke:#0b5d63,stroke-width:2px,color:#14161a
    classDef changed fill:#f6ecd9,stroke:#8a5a00,stroke-width:2px,color:#14161a
    classDef client fill:#f2f5f5,stroke:#5a6168,color:#14161a
    class PL,AN new
    class WS,RS,RI,INV,OMC changed
    class LSP,CLI,WEB client
```

*Teal: new. Ochre: changed. Grey: clients, whose use of the API changes but which
are not part of CRML's `:language` module.*

### 2.1 Class diagram of the target API

Stereotypes mark each class `new` or `changed`. `+` is public and `~` is
package-private. Removed members are listed in section 3, not drawn.

```mermaid
classDiagram
    direction TB

    class CrmlWorkspace {
        <<changed>>
        +put(URI uri, String text) Invalidation
        +remove(URI uri) Invalidation
        +resolve(URI uri) Analysis
        +resolve() List~Analysis~
        +resource(URI uri) CrmlResource
        +resources() List~CrmlResource~
        +load(URI uri, String text) CrmlResource
        +load(String text) CrmlResource
        +load(Path file) CrmlResource
        +loadLibraryPath() List~CrmlResource~
        +getIndex() RootIndex
        +getResourceSet() ResourceSet
        +validate(CrmlResource resource) Diagnostic
        +validate(EObject root) Diagnostic
    }

    class Invalidation {
        <<changed>>
        +resource() CrmlResource
        +changed() boolean
        +invalidated() List~CrmlResource~
        +cleared() List~ClearedReference~
    }

    class RootIndex {
        <<changed>>
        +lookup(String name) Lookup
        +names() Iterable~String~
        ~add(CrmlResource resource) void
        ~remove(CrmlResource resource) void
        ~dependents(Set~String~ names) List~CrmlResource~
        ~dependencies(CrmlResource resource) List~CrmlResource~
        ~reaches(String from, String to) boolean
    }

    class Pipeline {
        <<new, package-private>>
        ~resolve(List~CrmlResource~ resources, RootIndex index) List~Analysis~
        ~bind(..) BindResult
        ~link(..) LinkResult
        ~operatorParser(..) MixfixParser
        ~resolveOperatorCalls(..) CallResult
        ~lift(..) LiftResult
        ~check(..) List~CrmlDiagnostic~
    }

    class CrmlResource {
        <<changed>>
        +getText() String
        +getParsed() ParserResult
        +getHeader() RootHeader
        +getRoot() EObject
        +getSourceMap() SourceMap
        +getAnalysis() Analysis
        +isComplete() boolean
        +needsResolving() boolean
        +getDiagnostics() List~CrmlDiagnostic~
        ~rebuild() void
        ~install(Analysis analysis) void
    }

    class Analysis {
        <<new>>
        +diagnostics() List~CrmlDiagnostic~
        ~stages() List~StageResult~
    }

    CrmlWorkspace ..> Invalidation : returns
    CrmlWorkspace *-- RootIndex : names, dependents
    CrmlWorkspace *-- Pipeline : runs stages
    CrmlWorkspace "1" *-- "*" CrmlResource : one per URI
    CrmlResource --> "0..1" Analysis : getAnalysis()
    Pipeline ..> Analysis : produces
    Pipeline ..> RootIndex : looks names up in
    Invalidation --> "*" CrmlResource : invalidated
```

| Component | Owns | Change |
|---|---|---|
| `CrmlWorkspace` | Coordination: applying a change, invalidating, resolving, validating | Loses the stages (to `Pipeline`) and the dependency scan (to `RootIndex`) |
| `RootIndex` | Declared names ↔ files, dependency edges in both directions, transitive dependents and dependencies, cycle checks | Gains the edges; `add` and `remove` become package-private; the unused adapter and `of(..)` go |
| `Pipeline` | The stages bind, link, operator calls, lift and check, run in dependency order. It links the DOM of the resources it is given; it keeps no state between calls | New, package-private |
| `CrmlResource` | One handle per URI: text, parse tree, header, DOM, loading diagnostics, current `Analysis` | Loses `State`, the flags, unlinking and the findings list |
| `Analysis` | What one resolution or validation of one file found: its diagnostics, and its stage results for tests | New; replaces `resolved`, `linked`, `findings` and the stage part of `reported` |
| `Invalidation` | What one `put` or `remove` did | `unlinked()` and `rebuilt()` become `invalidated()`; `changed()` added |

## 3. API changes

### `CrmlWorkspace`

| Member | Change | Notes |
|---|---|---|
| `put(URI, String): Invalidation` | Replaces `reload(URI, String)` | The same steps, without unlinking. If the text equals `getText()`, it returns `changed() == false` and does nothing. `reload` has no caller outside the workspace. |
| `remove(URI): Invalidation` | New | Clears outside references into the file and its linked dependents, rebuilds the dependents, unloads the file and removes it from the resource set |
| `resolve(URI): Analysis` | New | Resolves the file and the dependencies it still needs, dependencies first |
| `resolve(): List<Analysis>` | Changed | Returns the analyses it made instead of `void`. Callers keep compiling. |
| `resource(URI)` | New | Looks up a resource without creating one |
| `load(URI, String)`, `load(String)` | Kept | `put`, then return the resource |
| `load(Path)`, `loadLibraryPath()`, `getLibraryPath()`, `resources()`, `getIndex()`, `getResourceSet()`, `validate(EObject)` | Kept | |
| `validate(CrmlResource)` | Changed | Resolves the file if needed, then installs a new `Analysis` that also holds the findings of EMF's own constraints. It no longer writes findings into a mutable list. |
| `bind`, `link`, `operatorParser`, `resolveOperatorCalls`, `lift`, `dependencyProblems`, `recordFindings`, `locate`, `dependenciesFirst` | Moved | To `Pipeline`, package-private and overridable by a test pipeline |
| `linkedDependents` (fixpoint scan), `reaches` | Moved | To `RootIndex` as `dependents` and `reaches`. Keeping only linked dependents stays in the workspace. |
| `invalidate`, `Changes` | Simplified | One path: clear outside references, then `rebuild()` |
| `clearReferencesInto`, `clear`, `Usages` | Kept | The `replaced` parameter goes: only whole files are cleared |

### `CrmlResource`

| Member | Change | Notes |
|---|---|---|
| `getText()` | New | The text the file was loaded from. `put` compares with it, and the LSP can drop its own `texts` map. |
| `rebuild()` | Kept | Now the only way a dependent is invalidated. It unloads and builds again from the kept parse tree. |
| `getAnalysis()`, `install(Analysis)` | New | `getAnalysis()` is null until the file is resolved, and again after it is loaded or rebuilt |
| `needsResolving()` | Changed | `getAnalysis() == null`. A file without a DOM is resolved too: its `Analysis` then holds only the problems of its dependencies, which today only `validate` reports. |
| `getDiagnostics()` | Changed | The diagnostics of loading (syntax, build), then `getAnalysis().diagnostics()` |
| `getErrors()`, `getWarnings()` | Kept | EMF API, filled from the diagnostics on load and on `install` |
| `isComplete()`, `getParsed()`, `getHeader()`, `getRoot()`, `getSourceMap()`, `getDiagnostics(Severity)` | Kept | |
| `enum State`, `getState()` | Removed | Callers test `getParsed().syntax().hasErrors()`, `isComplete()` or `getAnalysis()` |
| `unlink()`, `canUnlink()`, `relinkDeclarations()`, `topLevelValues()`, `BUILD_KINDS` | Removed | |
| `isLinked()`, `markLinked()`, `markResolved()`, `setFindings()`, `findings()`, `reported()` | Removed | No caller outside the workspace; replaced by `Analysis` |
| `reportError(EObject, Kind, String)` | Removed | Translation returns its diagnostics |

### `Invalidation`

| Member | Change | Notes |
|---|---|---|
| `resource()`, `cleared()`, `ClearedReference` | Kept | For `remove`, `resource()` is the removed resource |
| `changed()` | New | False when `put` got the text the file already had |
| `invalidated()` | New | The dependents that were rebuilt. Replaces `unlinked()` and `rebuilt()`. |

### Other classes

| Class | Change | Notes |
|---|---|---|
| `RootIndex` | Changed | `lookup`, `names` and `Lookup` unchanged. `add` and `remove` become package-private once the LSP uses `remove(uri)`. New package-private `dependents`, `dependencies` and `reaches`. The adapter on the resource set and `of(ResourceSet)` / `of(EObject)` are removed: nothing calls them. |
| `Analysis` | New | `diagnostics()` is unmodifiable. `stages()` is package-private: `StageResult` exists for tests (its own Javadoc says so). |
| `Pipeline` | New, package-private | The workspace gets a package-private constructor that takes a `Pipeline`, so tests can inject an inspecting one in place of `InspectingWorkspace` |
| `DOMVisitor` | Trimmed | Removed: `DOMVisitor(SourceMap, EObject)`, `rebuild(EObject)`, `canRebuild(..)`, `constructorForm(..)`, `relink(..)`. Kept: building, linking, operator calls. |
| `SourceMap` | Trimmed | Removed: `linkHosts()`. `forget` becomes private: only `replace`, which the operator-call stage uses, still calls it. |
| `OMCv2` | Changed | `translateModel` stops recording errors on the resources (`mark` → `reportError`); the diagnostics are only in the `TranslationResult` |
| `RELINKING.md` | Changed | §2 "Dependent text files are unlinked in place" and §6 are replaced by "rebuilt"; §5 and §9 updated to match |

## 4. Lifecycle of a file

```mermaid
stateDiagram-v2
    direction LR
    [*] --> BUILT : put / load
    BUILT --> BUILT : put with changed text
    BUILT --> RESOLVED : resolve(uri), resolve(), validate
    RESOLVED --> BUILT : rebuild(), or put with changed text
    BUILT --> [*] : remove
    RESOLVED --> [*] : remove
    note right of RESOLVED
        rebuild() runs when anything the file
        depends on, directly or transitively,
        is added, changed or removed.
        The DOM is partial if loading found
        syntax or build errors; that is not a state.
    end note
```

These are not values of an enum. `RESOLVED` means `getAnalysis() != null`. A
file whose text cannot be built into a DOM is still `BUILT`, with no root.

## 5. Supported operations

The participants are the same in every diagram. "Linked" means resolved, or
with a dependency bound, as today: a file that was never linked refers to
nothing and is not rebuilt. A file without a DOM counts once it is resolved,
so that its dependency problems are computed again.

### 5.1 Adding a file wakes up the dependents that were missing it

F is a new file declaring library L, and M already depended on L.

```mermaid
sequenceDiagram
    autonumber
    participant ED as Editor / CLI
    participant WS as CrmlWorkspace
    participant RI as RootIndex
    participant RS as CrmlResource

    ED->>WS: put(F, text)
    WS->>RS: create F, load(text)
    Note over RS: doLoad keeps text, parse tree, header; builds the DOM
    RS-->>WS: getHeader(): declares library L
    WS->>RI: add(F)
    WS->>RI: dependents({L})
    RI-->>WS: {M}, which missed L until now
    WS->>WS: clear references from outside {M} into {M}
    loop each linked file of {M}
        WS->>RS: rebuild()
    end
    WS-->>ED: Invalidation(F, changed, invalidated M, cleared)
    Note over ED,WS: The editor resolves the open files in invalidated() again (5.4)
```

### 5.2 Editing a file: the same text costs nothing, changed text rebuilds one closure

L declared N and now declares N′, which equals N unless the edit renamed it.
These are today's `reload()` steps without unlinking, plus the text check.

```mermaid
sequenceDiagram
    autonumber
    participant ED as Editor / CLI
    participant WS as CrmlWorkspace
    participant RI as RootIndex
    participant RS as CrmlResource

    ED->>WS: put(L, text′)
    WS->>RS: getText() of L
    alt text′ equals it
        WS-->>ED: Invalidation(L, not changed)
    else text changed
        WS->>RI: dependents({N})
        RI-->>WS: D_old
        WS->>WS: clear references from outside into L and D_old
        WS->>RI: remove(L)
        WS->>RS: unload L, load(text′)
        WS->>RI: add(L), now declaring N′
        loop each linked file of D_old
            WS->>RS: rebuild()
        end
        WS->>RI: dependents({N′})
        RI-->>WS: D_new, the same as D_old unless renamed
        WS->>WS: clear references from outside into D_new \ D_old
        loop each linked file of D_new \ D_old
            WS->>RS: rebuild()
        end
        WS-->>ED: Invalidation(L, changed, invalidated D_old ∪ D_new, cleared)
    end
```

A caller that changed a DOM in code and puts the same text again to reset it
gets nothing back: the text did not change. It must remove the file first.
No test on `elephant` does this: both reload tests load different text.

### 5.3 Removing a file: its dependents fall back to a missing dependency

L declared N. This replaces the LSP's hand-written `close`.

```mermaid
sequenceDiagram
    autonumber
    participant ED as Editor / CLI
    participant WS as CrmlWorkspace
    participant RI as RootIndex
    participant RS as CrmlResource

    ED->>WS: remove(L)
    WS->>RI: dependents({N})
    RI-->>WS: D
    WS->>WS: clear references from outside into L and D
    WS->>RI: remove(L)
    WS->>RS: unload L, remove it from the ResourceSet
    loop each linked file of D
        WS->>RS: rebuild()
    end
    WS-->>ED: Invalidation(L, changed, invalidated D, cleared)
    Note over RI,RS: Resolving D again reports MISSING_DEPENDENCY for N
```

### 5.4 Resolving on demand resolves stale dependencies first, without parsing again

Diagnostics, hover, completion, go-to-definition and translation start here.
M depends on A, which depends on L, and all three need resolving. Their DOMs
are built already: resolving only binds, links, resolves operator calls, lifts
and checks.

```mermaid
sequenceDiagram
    autonumber
    participant ED as Editor / CLI
    participant WS as CrmlWorkspace
    participant RI as RootIndex
    participant PL as Pipeline
    participant RS as CrmlResource

    ED->>WS: resolve(M)
    alt M is resolved
        WS-->>ED: getAnalysis() of M
    else M needs resolving
        WS->>RI: dependencies(M)
        RI-->>WS: {A, L}
        WS->>PL: resolve(the ones of M, A, L that need it, index)
        Note over PL: bind each, then order dependencies first (cycles cut, as today)
        loop r in L, A, M
            PL->>RS: link, operator calls, lift on the DOM of r
        end
        loop r in L, A, M
            PL->>PL: check r: dependency problems and CRML rules
        end
        PL-->>WS: Analysis of L, A, M
        loop r in L, A, M
            WS->>RS: install(Analysis)
        end
        WS-->>ED: Analysis of M
    end
```

Checks run after every file has been linked, as today, because a rule may look
into the files a file depends on. If a test pipeline stops after a stage, no
`Analysis` is installed and the file still needs resolving, as today.

## 6. What each caller changes to

| Caller | Today | Proposed |
|---|---|---|
| LSP diagnostics | `load(uri, text)`, `resolve()`, `validate(resource)` | Unchanged calls; `load` returns at once for unchanged text. Optionally, the LSP republishes diagnostics for the open files in `put(..).invalidated()`. |
| LSP hover, completion, definition | `load` and `resolve()` on every request, invalidating every dependent each time | `load`, then `resolve(uri)`. Nothing is invalidated when the text did not change. |
| LSP close | `getIndex().remove`, `unload()` and removal from the resource set by hand; dependents are not invalidated | `remove(uri)` |
| LSP `texts` map | Kept next to the workspace, for positions in other files | `resource.getText()` |
| LSP dependable roots, definitions | `getIndex().names()`, `getIndex().lookup(name)` | Unchanged |
| LSP translate | Calls `Transformer` itself to keep translation errors off the library resources | `OMCv2.translateModel`; its diagnostics are only in the result |
| CLI `Job` | One workspace per file: `load(path)`, `getParsed()` for `--print-ast`, `getState() == SYNTAX_ERRORS`, `resolve()`, `validate(resource)` | The same, with `getParsed().syntax().hasErrors()` in place of `getState()` |
| Browser `CrmlWeb.translate` | `load(text)`, `getState() == SYNTAX_ERRORS`, `resolve()` | The same, with `getParsed().syntax().hasErrors()` |
| Tests | Assert on `State`, `isComplete()`, `needsResolving()`; `InspectingWorkspace` overrides the stages | `State` assertions move to the syntax check or `getAnalysis()`; `InspectingWorkspace` becomes an inspecting `Pipeline` |

## 7. Migration

Steps 1 to 4 are small, independent and can ship in any order. Each later step
states what it buys; none depends on a step after it.

1. **Characterization tests.** Pin down what dependents see after an edit, a
   rename and a removal. Today's two reload tests
   (`CrmlWorkspaceTest.reloadingTextReplacesTheResource`,
   `SourceMapTest.reloadingReplacesTheMap`) only check the reloaded file
   itself.
2. **Skip unchanged text.** Add `getText()`, rename `reload` to `put` with
   the text check, and return `changed()`. This alone stops the LSP from
   invalidating every dependent on each request.
3. **Add `remove(uri)`.** Move the LSP's `close` to it, then make
   `RootIndex.add` and `remove` package-private.
4. **Return translation diagnostics.** `OMCv2.translateModel` stops calling
   `reportError`; remove `reportError`; the LSP calls `translateModel`.
5. **Always rebuild dependents.** Route every invalidation through
   `rebuild()`, first behind a flag, and compare diagnostics over the test
   corpus and measure the cost. Then delete unlinking and the members listed
   as removed, merge `unlinked()` and `rebuilt()` into `invalidated()`, and
   update `RELINKING.md`. *Buys:* the unlinking code of section 1, item 2
   goes, and there is one invalidation path instead of two.
6. **Introduce `Analysis`.** It replaces `State`, the flags, `findings` and
   the stage part of `reported`, and `validate` installs a new one. *Buys:* one
   owner for a file's resolution state; diagnostics replaced whole instead of
   edited by nine methods.
7. **Extract `Pipeline`.** Move the stages out of `CrmlWorkspace`, with a
   package-private constructor to inject a test pipeline. *Buys:* the
   workspace only coordinates, and tests inspect stages without subclassing
   the workspace.
8. **Dependency edges in `RootIndex`.** Replace the fixpoint scan and
   `reaches` with edges kept on `add` and `remove`. *Buys:* invalidation costs
   in proportion to the affected set. Optional while workspaces stay small.
9. **Resolve on demand.** Add `resolve(uri)`, and make `resolve()` return its
   analyses. *Buys:* an LSP request resolves only the document and its
   dependencies, not every file that needs resolving.

## 8. Open questions

- **Declaration identity.** After step 5, a dependent's declarations are new
  objects after each change to a dependency. References to them from models
  built in code are cleared and reported in `cleared()`, where unlinking kept
  them. Does any caller outside tests hold such references?
- **Cost of a widely used library.** Editing a library that every loaded file
  uses rebuilds the DOM of every linked dependent from its parse tree, eagerly.
  Step 5 measures it. Step 9 limits *resolving* to the files that are asked
  for, but not rebuilding.
- **Proxies.** `rebuild()` unloads, so the old objects become proxies, though
  nothing refers to them once outside references are cleared. Detaching the
  root without unloading would save that walk. Not proposed until step 5's
  measurements show it matters.
- **No early cutoff.** Dependents could skip rebuilding when a library's
  declarations did not change. A reloaded library's objects are all new,
  though, so its dependents must be linked again anyway. Skipping that needs
  either symbolic references between files, which `RELINKING.md` §2 rejects
  ("Linking is eager, not derived"), or keeping a library's declaration
  objects across its own reload.
- **Resetting a DOM changed in code.** With the text check, `put` of the same
  text does not reset a DOM that was changed in code (5.2). Does anything
  need such a reset, and does it deserve an API?
- **EMF stays.** One `ResourceSet` remains the holder of the model, because
  the metamodel is EMF and the compiler expects EMF objects.
- **Observers of the resource set.** The `viatra-teavm-demo` branch, not yet
  in `elephant`, adds an incremental validator that follows the resource set
  through EMF notifications. If it is merged, rebuilding every dependent
  replaces more objects than unlinking did, so the validator sees more churn.

## 9. Future work, not proposed

- **Batches** (`ChangeSet`: several puts and removes, one `Invalidation`).
  Nothing batches today: the LSP's `didChangeWatchedFiles` is empty, and
  invalidating files that were never linked already costs nothing.
- **Reading a file from disk again** (`read(Path)`, see `RELINKING.md` §9 "No
  reload from disk"). No caller needs it until the LSP watches files.
- **Generation counters** on the workspace and on each `Analysis`. The LSP
  analyses on a single thread, and nothing would read them.
- **One parse for the LSP.** The LSP parses each text itself
  (`ParsedDocument`), because it needs every token and code-point ranges for
  syntax errors, which `ParserResult` does not keep. Sharing one parse would
  need `ParserResult` to keep them.
