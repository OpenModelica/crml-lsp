# Backlog

Requested changes to the language server and the VS Code extension that are
not implemented yet. Each entry says what is wrong or missing, how to see it,
why it happens and what a fix could look like.

## Completion in operator and template declarations

Status: fixed (2026-12-16).
- In a header, where the parser expects a quoted keyword
  (`CompletionContext.header`), completion now offers a new keyword
  `'${1:keyword}'`, and a type there inserts a parameter (`Boolean ${1:name}`).
- `=` is offered wherever the parser expects it, as `is` is, and asks for
  completion again for the value.
- `f(Boolean a)` after the brackets, in the table below, is not CRML: a
  program-style operator is named first, as in
  `Operator f is Operator [ Boolean ] (Boolean a) = …`, and after its
  parameters `=` is offered.

While an operator is being declared, for example in a library, completion
does not offer what can come next in its header. The `|` marks the cursor:

| Text before the cursor | Offered | Missing |
|---|---|---|
| `Operator [ Boolean ] 'during' Boolean b \|` | the built-in types | `=` (the body follows), another quoted keyword (`'…'`), another parameter |
| `Operator [ Boolean ] 'during' \|` | the built-in types | a quoted keyword (`'…'`); the classes in scope as parameter types |
| `Operator [ Boolean ] \|` | the built-in types | a quoted keyword (a prefix operator), a name followed by `(` (a program-style operator) |
| `Operator [ Boolean ] f(Boolean a) \|` | nothing | `=` |
| `Template \|`, `Template b 'x' \|` | nothing | a parameter name, a quoted keyword, `=` |

Cause:

- Completion offers only keywords that are words. `Vocabulary.WORDS` keeps
  the literal tokens that match `[A-Za-z_][A-Za-z0-9_]*`, so `=` is never
  offered, although the parser expects it there.
- A quoted keyword (`USER_KEYWORD`) is a token class, not a literal, so
  nothing proposes one.
- At these places the completion context is `TYPE` or `OTHER`. Neither one
  proposes a template for the rest of the header.

Possible fix:

- Add a place for an operator or template header to `CompletionContext`.
- In that place, offer:
  - `=`, inserted as `= ${1:body};`;
  - a quoted keyword as a snippet `'${1:keyword}'`;
  - a parameter as `${1:Type} ${2:name}` (a bare name in a template);
  - the classes in scope as parameter types, as well as the built-in ones.
- Then offer `=` wherever the grammar expects it, also after `f(Boolean a)`.

## Error "name must not be falsy" while editing

Status: fixed (2026-12-16). `DocumentSymbols` now takes a name only from an
identifier that is in the text, and leaves out a symbol without one.
`DocumentSymbolsTest.neverOutlinesASymbolTheClientRejects` checks the outline
of every unfinished text on the way to a few complete ones.

VS Code logs this error from the extension host, and the outline,
breadcrumbs and *Go to Symbol* of the document get nothing for that version
of the text:

```
Error: name must not be falsy
	at Ui.validate (…/extensionHostProcess.js)
	at asDocumentSymbol (…/editors/vscode/dist/extension.js)
	at asDocumentSymbol (…/editors/vscode/dist/extension.js)
	at Object.asDocumentSymbols (…/editors/vscode/dist/extension.js)
	at _provideDocumentSymbols (…/editors/vscode/dist/extension.js)
```

Cause: the server's outline (`textDocument/documentSymbol`) sends a symbol
with an empty name. VS Code rejects the whole outline when one of its symbols
has an empty name. It happens while a declaration is unfinished, for example
in a class:

```crml
library L is {
  class K is {
    Boolean
  };
};
```

The `Boolean` member gives a `Field` with the name `""`, as a child of
`K`. The two `asDocumentSymbol` frames in the trace are that nesting. When
the parser recovers, it leaves an `id` rule that matched nothing: the rule
has no children, but its start token is a real token (`}`). So the check in
`DocumentSymbols.symbol` (`present(id.getStart())`) passes, and
`id.getText()` is empty.

Possible fix: in `DocumentSymbols`, treat an `id` without an `IDENT` token,
or with empty text, as missing: leave the symbol out, as is already done for
an id the parser invented. Do the same in `nameOf`, which then gives `?`.
Add a test that walks the outline of incomplete texts and checks that no
name is empty.
