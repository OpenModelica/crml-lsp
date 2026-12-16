package org.openmodelica.crml.lsp.features.completion;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.lsp4j.Command;
import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemKind;
import org.eclipse.lsp4j.CompletionItemLabelDetails;
import org.eclipse.lsp4j.CompletionList;
import org.eclipse.lsp4j.InsertTextFormat;
import org.eclipse.lsp4j.MarkupContent;
import org.eclipse.lsp4j.MarkupKind;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.eclipse.lsp4j.TextEdit;
import org.eclipse.lsp4j.jsonrpc.messages.Either;
import org.openmodelica.crml.lsp.document.ParsedDocument;
import org.openmodelica.crml.lsp.document.Vocabulary;
import org.openmodelica.crml.lsp.scope.ScopeSnapshot;

import crml.language.grammar.crmlLexer;

/**
 * The completion items at a cursor: the operators, values and types in scope
 * (from a {@link ScopeSnapshot}), the built-in expression forms, and the
 * keywords the grammar allows ({@link KeywordCompletion}).
 *
 * <p>After the dot of a path ({@code p1.inlet.|}), the members of the class
 * the path reaches, inherited ones included: each name is looked up in the
 * class the previous one is declared to be (or to be a set of), as the linker
 * does. {@code element} is proposed only if the path is a set.
 *
 * <p>An operator is inserted with a tab stop for each operand, filled with
 * the parameter's name. Where a value can start, the operators taking an
 * operand on their left come first, with a tab stop for it too; after a
 * value, the same operators are proposed without it. Items are ranked by
 * group, then by whether their type is the one declared for the value being
 * written, then the document's own declarations before those of libraries.
 *
 * <p>Where a whole construct can be written and the line ends after the
 * cursor, the clients that take snippets get it as a template, with a tab
 * stop for each part to fill in:
 * <ul>
 * <li>a type where a declaration starts: {@code Boolean ${name} is ${value};},
 *     for a class {@code Pump ${name} is ${new Pump};};</li>
 * <li>{@code model}, {@code library}: {@code model ${Name} is { … };}, named
 *     after the file;</li>
 * <li>{@code class}: {@code class ${Name} is { … };}.</li>
 * </ul>
 *
 * <p>Where a definition or binding can start, {@code =} (as {@code is}). In
 * the header of an operator or template, a new quoted keyword
 * {@code '${keyword}'}; in an operator's, a type inserts a parameter of that
 * type, {@code Boolean ${name}}.
 */
public final class CompletionEngine {

    /**
     * The character that asks for completion as it is typed: the dot of a
     * path, after which the members of what it reaches are proposed.
     */
    public static final String MEMBER_TRIGGER = ".";

    /**
     * The characters that ask for completion as they are typed: the dot of a
     * path, and the brackets and comma after which a type is written, in an
     * operator header ({@code Operator [}, {@code (Boolean a,}).
     */
    public static final List<String> TRIGGER_CHARACTERS = List.of(MEMBER_TRIGGER, "[", "(", ",");

    /**
     * True if a member of a path is written at {@code position}: the text
     * before it ends with a path and its dot. A completion the dot asked for
     * answers nothing elsewhere, e.g. after the dot of a number.
     */
    public static boolean atMember(ParsedDocument document, Position position) {
        return CompletionContext.at(document, position).place == CompletionContext.Place.MEMBER;
    }

    /**
     * True if typing {@code character} just before {@code position} is
     * answered: the dot where a member is written, the others where a type
     * is. Elsewhere, e.g. the parenthesis of an expression, typing goes on
     * undisturbed: a list opened there would take the Enter of a new line.
     */
    public static boolean answersTrigger(ParsedDocument document, Position position, String character) {
        if (MEMBER_TRIGGER.equals(character)) return atMember(document, position);
        return TRIGGER_CHARACTERS.contains(character)
            && CompletionContext.at(document, position).place == CompletionContext.Place.TYPE;
    }

    /** What the client can do, from its capabilities. */
    public static final class ClientSupport {
        public static final ClientSupport FULL = new ClientSupport(true, true, true);

        final boolean snippets;
        final boolean labelDetails;
        final boolean markdown;

        public ClientSupport(boolean snippets, boolean labelDetails, boolean markdown) {
            this.snippets = snippets;
            this.labelDetails = labelDetails;
            this.markdown = markdown;
        }
    }

    /** A model or library a document can depend on. */
    public static final class Root {
        final String name;
        /** {@code model} or {@code library}. */
        final String kind;
        /** The comment at the top of its file; null if there is none. */
        final String documentation;

        public Root(String name, String kind, String documentation) {
            this.name = name;
            this.kind = kind;
            this.documentation = documentation;
        }
    }

    /** The values of the Boolean type, proposed with the values in scope. */
    private static final List<String> BOOLEAN_VALUES = Arrays.asList("true", "false", "undecided", "undefined");

    /** A built-in expression made of several keywords, inserted whole. */
    private static final class Form {
        final String keyword;
        final String label;
        final String[] parts;

        /** @param parts the form as words and {@code $name} operands */
        Form(String keyword, String label, String... parts) {
            this.keyword = keyword;
            this.label = label;
            this.parts = parts;
        }
    }

    private static final List<Form> FORMS = Arrays.asList(
        new Form("if", "if … then … else …", "if", "$condition", "then", "$value", "else", "$otherwise"),
        new Form("integrate", "integrate … on …", "integrate", "$value", "on", "$period"),
        new Form("duration", "duration … on …", "duration", "$condition", "on", "$period"),
        new Form("trim", "trim … on …", "trim", "$value", "on", "$period"),
        new Form("when", "when … then …", "when", "$event", "then", "$value"),
        new Form("new", "new … …", "new", "$Type", "$value"));

    /** The keywords that start a model, a library or a class, inserted as a template with a body. */
    private static final List<String> BLOCK_KEYWORDS = Arrays.asList("model", "library", "class");
    /** The name in a template where nothing better is known. */
    static final String DEFAULT_ROOT_NAME = "Name";
    /** The name of a variable in a declaration template. */
    static final String VARIABLE_NAME = "name";
    /** The value of a variable in a declaration template, if its type is not a class. */
    static final String VALUE = "value";

    /** The command that asks the client for completion again, e.g. for the value after an inserted {@code =}. */
    static final String TRIGGER_SUGGEST = "editor.action.triggerSuggest";
    /** The keyword a quoted keyword template proposes. */
    static final String KEYWORD_NAME = "keyword";
    /** The parameter of an operator or template template. */
    static final String PARAMETER_NAME = "x";
    static final String OPERATOR_WORD = "Operator";
    static final String TEMPLATE_WORD = "Template";
    /** The name of a named operator template. */
    static final String OPERATOR_NAME = "f";
    /** The label of the named operator template, its shape following: the keyword item inserts the unnamed one. */
    static final String NAMED_OPERATOR = "Operator …";
    /**
     * The types an operator template offers, for its result and parameter.
     * Boolean comes last: an operator from Booleans to a Boolean is what a
     * template is for.
     */
    static final List<String> OPERATOR_TYPES = Arrays.asList(
        "Real", "Integer", "Clock", "Event", "Period", "Periods", "Requirement", "String", "Boolean");
    private static final String OPERATOR_SHAPE = " [ … ] '…' … = …;";

    /** A punctuation mark of the grammar offered where it is expected. */
    private static final class Punctuation {
        final String text;
        final int type;
        final String detail;

        Punctuation(String text, String detail) {
            this.text = text;
            this.type = CompletionContext.tokenType("'" + text + "'");
            this.detail = detail;
        }
    }

    private static final List<Punctuation> PUNCTUATION = Arrays.asList(
        new Punctuation(";", "ends the element"),
        new Punctuation(",", "the next one follows"),
        new Punctuation("]", "closes the bracket"),
        new Punctuation(")", "closes the parenthesis"),
        new Punctuation("}", "closes the braces"),
        new Punctuation("{", "opens braces"),
        new Punctuation("[", "opens a bracket"),
        new Punctuation("(", "opens a parenthesis"));
    private static final int LEFT_BRACKET = CompletionContext.tokenType("'['");
    private static final int OPERATOR_TOKEN = CompletionContext.tokenType("'Operator'");
    /** The words a file starts with, before the name of its model, library or package. */
    private static final Set<Integer> DEFINITION_TYPES = new HashSet<>(Arrays.asList(
        CompletionContext.tokenType("'model'"), CompletionContext.tokenType("'library'"),
        CompletionContext.tokenType("'package'")));
    private static final int LEFT_BRACE = CompletionContext.tokenType("'{'");
    /** The tokens after which a brace opens a body: {@code class C is {}, {@code model M is ETL union {}. */
    private static final Set<Integer> BODY_OPENERS = new HashSet<>(Arrays.asList(
        CompletionContext.tokenType("'is'"), CompletionContext.tokenType("'='"), CompletionContext.tokenType("'union'")));

    // Tiers, in the order they are listed (see rank).
    /**
     * Ahead of the tiers, where an element of a library starts: what a
     * library is written for, operators, templates and classes.
     */
    static final int LIBRARY_ELEMENT = 0;
    /** From the code: its values, members, classes, operators, dependencies, root name. */
    static final int CODE = 1;
    /** Constructs of the language, inserted whole: templates and built-in forms. */
    static final int CONSTRUCT = 2;
    /** Words of the language: keywords, built-in types and values, built-in functions. */
    static final int VOCABULARY = 3;
    /** Tokens of the grammar: punctuation, {@code =}, a new quoted keyword. */
    static final int GRAMMAR = 4;

    /** What a library is written for, in the order listed where one of its elements starts. */
    private static final List<String> LIBRARY_ELEMENTS = Arrays.asList(OPERATOR_WORD, NAMED_OPERATOR, TEMPLATE_WORD, "class");

    // Orders within the code's tier.
    /** An operator that takes the value just written as its left operand, continuing it. */
    private static final int CONTINUING_OPERATOR = 0;
    private static final int OPERATOR = 1;
    private static final int NAME = 2;
    /** {@code element} after a path to a set. */
    private static final int AFTER_NAME = 3;
    // Orders within the words' tier.
    /** A value of the language: true, false, undecided, undefined. */
    private static final int VALUE_WORD = 0;
    private static final int KEYWORD_WORD = 1;

    private final ParsedDocument document;
    private final CompletionContext context;
    private final ClientSupport support;
    private final Range range;
    /** The documentation of the items, by the id in their data, for completionItem/resolve. */
    private final Map<String, String> documentation;
    /** The name a model or library template proposes. */
    private final String rootName;
    /** True if the document declares a library: see {@link #LIBRARY_ELEMENT}. */
    private final boolean inLibrary;
    private final List<CompletionItem> items = new ArrayList<>();
    /**
     * True if typing on may bring new items, so the client must ask again:
     * an object whose name starts with the word typed, but is longer, has
     * members, which are proposed once its whole name is typed.
     */
    private boolean incomplete;

    private CompletionEngine(ParsedDocument document, CompletionContext context, ClientSupport support,
                             Map<String, String> documentation, String rootName) {
        this.document = document;
        this.context = context;
        this.support = support;
        this.range = context.range(document);
        this.documentation = documentation;
        this.rootName = rootName == null ? DEFAULT_ROOT_NAME : rootName;
        this.inLibrary = document.tree != null && document.tree.definition_type() != null
            && "library".equals(document.tree.definition_type().getText());
    }

    /**
     * The items at {@code position}, given what is in scope there.
     *
     * @param documentation receives the documentation of the items, by the id in their data
     */
    static List<CompletionItem> complete(ParsedDocument document, Position position, ScopeSnapshot scope,
                                         ClientSupport support, Map<String, String> documentation) {
        return complete(document, position, scope, java.util.Collections.<Root>emptyList(), support, documentation);
    }

    /**
     * As {@link #complete(ParsedDocument, Position, ScopeSnapshot, ClientSupport, Map)},
     * with the models and libraries the document can depend on.
     */
    static List<CompletionItem> complete(ParsedDocument document, Position position, ScopeSnapshot scope,
                                         List<Root> roots, ClientSupport support, Map<String, String> documentation) {
        return complete(document, position, scope, roots, support, documentation, null).getItems();
    }

    /**
     * As {@link #complete(ParsedDocument, Position, ScopeSnapshot, List, ClientSupport, Map)},
     * with the name a model or library template proposes, e.g. that of the
     * file; null for {@link #DEFAULT_ROOT_NAME}.
     */
    public static CompletionList complete(ParsedDocument document, Position position, ScopeSnapshot scope,
                                          List<Root> roots, ClientSupport support, Map<String, String> documentation,
                                          String rootName) {
        CompletionContext context = CompletionContext.at(document, position);
        CompletionEngine engine = new CompletionEngine(document, context, support, documentation, rootName);
        engine.collect(scope, roots);
        CompletionList list = new CompletionList(engine.incomplete, engine.items);
        if (engine.wordIsWhole()) {
            CompletionList after = afterWord(document, position, context, scope, roots, support, documentation, rootName);
            // Choosing the word itself again would change nothing.
            list.getItems().removeIf(engine::insertsTheWord);
            list.getItems().addAll(after.getItems());
            list.setIsIncomplete(list.isIncomplete() || after.isIncomplete());
        }
        return list;
    }

    /**
     * True if the word before the cursor is written whole: it ends at the
     * cursor, and no item completes it to more than it is, e.g. the name in
     * {@code class MyClass|} or the keyword in {@code class MyClass is|}.
     * What follows it is proposed then instead.
     */
    private boolean wordIsWhole() {
        String word = context.prefix;
        if (word.isEmpty() || context.quoted() || context.place == CompletionContext.Place.NONE) return false;
        if (context.rangeEnd > context.end) return false;
        if (context.end < document.text.length() && KeywordCompletion.isWordChar(document.text.charAt(context.end))) {
            return false;
        }
        for (CompletionItem item : items) {
            if (insertsTheWord(item)) continue;
            String filter = item.getFilterText() != null ? item.getFilterText() : item.getLabel();
            if (filter.regionMatches(true, 0, word, 0, word.length())) return false;
        }
        return true;
    }

    /** True if the item inserts just the word being typed, as it is: {@code is} for {@code class C is|}. */
    private boolean insertsTheWord(CompletionItem item) {
        TextEdit edit = item.getTextEdit() == null ? null : item.getTextEdit().getLeft();
        return edit != null && edit.getNewText().equals(context.prefix) && context.rangeEnd == context.end;
    }

    /**
     * What may follow the whole word before the cursor, as after a blank: the
     * items insert at the cursor, after a space ({@code class MyClass| } →
     * {@code class MyClass is}).
     */
    private static CompletionList afterWord(ParsedDocument document, Position position, CompletionContext context,
                                            ScopeSnapshot scope, List<Root> roots, ClientSupport support,
                                            Map<String, String> documentation, String rootName) {
        String text = document.text.substring(0, context.end) + " " + document.text.substring(context.end);
        ParsedDocument spaced = ParsedDocument.parse(text);
        CompletionContext after = CompletionContext.at(spaced, spaced.positions.positionOfOffset(context.end + 1));
        CompletionEngine engine = new CompletionEngine(spaced, after, support, documentation, rootName);
        engine.collect(scope, roots);
        Range cursor = new Range(position, position);
        for (CompletionItem item : engine.items) {
            TextEdit edit = item.getTextEdit() == null ? null : item.getTextEdit().getLeft();
            String inserted = edit != null ? edit.getNewText() : item.getInsertText() != null ? item.getInsertText() : item.getLabel();
            item.setTextEdit(Either.forLeft(new TextEdit(cursor, " " + inserted)));
            item.setInsertText(null);
        }
        return new CompletionList(engine.incomplete, engine.items);
    }

    private void collect(ScopeSnapshot scope, List<Root> roots) {
        Set<String> covered = new HashSet<>();
        switch (context.place) {
            case VALUE:
                for (ScopeSnapshot.OperatorInfo operator : scope.operators) {
                    operator(operator, operator.leftOperand() ? CONTINUING_OPERATOR : OPERATOR, false);
                }
                for (ScopeSnapshot.Declaration value : scope.values) {
                    declaration(value, CompletionItemKind.Variable);
                    pathOn(value);
                }
                for (String value : BOOLEAN_VALUES) {
                    if (expected(value)) {
                        constant(value, "Boolean");
                        covered.add(value);
                    }
                }
                for (Form form : FORMS) {
                    if (expected(form.keyword)) {
                        form(form);
                        covered.add(form.keyword);
                    }
                }
                break;
            case AFTER_VALUE:
                for (ScopeSnapshot.OperatorInfo operator : scope.operators) {
                    if (operator.leftOperand()) operator(operator, CONTINUING_OPERATOR, true);
                }
                break;
            case MEMBER:
                members(scope, covered);
                break;
            case TYPE:
                for (ScopeSnapshot.Declaration type : scope.types) {
                    CompletionItem item = declaration(type, CompletionItemKind.Class);
                    // The types in scope are classes: an object is made with new.
                    if (templates() && context.declaration) declarationTemplate(item, type.name, "new " + type.name);
                    else if (parameters()) parameterTemplate(item, type.name);
                    covered.add(type.name);
                }
                break;
            case DEPENDENCY:
                for (Root root : roots) dependency(root, true);
                break;
            case FLATTENED:
                for (Root root : roots) dependency(root, false);
                break;
            case OTHER:
                break;
            case NONE:
                return;
        }
        if (context.quoted()) return;
        if (context.header) userKeyword();
        if (context.expected.contains(CompletionContext.EQUALS)) equalsSign();
        punctuation();
        rootName();
        keywords(covered);
    }

    private boolean expected(String keyword) {
        for (Map.Entry<Integer, String> word : Vocabulary.WORDS.entrySet()) {
            if (word.getValue().equals(keyword)) return context.expected.contains(word.getKey());
        }
        return false;
    }

    // ---------------------------------------------------------------------
    // Operators
    // ---------------------------------------------------------------------

    /**
     * @param afterValue the left operand is already written: the item starts
     *        at the operator's first keyword
     */
    private void operator(ScopeSnapshot.OperatorInfo operator, int group, boolean afterValue) {
        List<String> label = new ArrayList<>();
        List<String> snippet = new ArrayList<>();
        List<String> plain = new ArrayList<>();
        List<String> keywords = new ArrayList<>();
        int stop = 0;
        for (int i = 0; i < operator.header.size(); i++) {
            ScopeSnapshot.Part part = operator.header.get(i);
            if (part.isKeyword()) {
                label.add(part.keyword);
                snippet.add(escape(part.keyword));
                plain.add(part.keyword);
                keywords.add(part.keyword);
            } else {
                label.add(part.name);
                if (afterValue && i == 0) continue;
                snippet.add("${" + (++stop) + ":" + escape(part.name) + "}");
                plain.add(part.name);
            }
        }
        CompletionItem item = new CompletionItem(String.join(" ", label));
        item.setKind(CompletionItemKind.Operator);
        String filter = String.join(" ", keywords);
        item.setFilterText(context.quoted() ? filter : filter.replace("'", ""));
        insert(item, String.join(" ", snippet), String.join(" ", plain));
        details(item, operator.resultType, operator.source);
        rank(item, CODE, group, operator.resultType, operator.source.own);
        document(item, "```crml\n" + operator.signature() + "\n```", operator.source);
        items.add(item);
    }

    // ---------------------------------------------------------------------
    // Values, types, built-in forms, keywords
    // ---------------------------------------------------------------------

    private CompletionItem declaration(ScopeSnapshot.Declaration declaration, CompletionItemKind kind) {
        CompletionItem item = new CompletionItem(declaration.name);
        item.setKind(kind);
        item.setTextEdit(Either.forLeft(new TextEdit(range, declaration.name)));
        details(item, declaration.type, declaration.source);
        rank(item, CODE, NAME, declaration.type, declaration.source.own);
        String signature = declaration.type == null ? "class " + declaration.name : declaration.type + " " + declaration.name;
        document(item, "```crml\n" + signature + "\n```", declaration.source);
        items.add(item);
        return item;
    }

    /**
     * The members of the class the path reaches. If the path cannot be
     * followed, nothing but what the grammar allows; if it can, also
     * {@code element} only where the path is a set.
     */
    private void members(ScopeSnapshot scope, Set<String> covered) {
        ScopeSnapshot.Declaration owner = scope.value(context.path.get(0));
        boolean set = owner != null && owner.set;
        for (String name : context.path.subList(1, context.path.size())) {
            if (owner == null) break;
            owner = owner.cls == null ? null : owner.cls.member(name);
            set |= owner != null && owner.set;
        }
        if (owner == null || owner.cls == null) return;
        if (!set) covered.add("element");
        for (ScopeSnapshot.Declaration member : owner.cls.members()) {
            CompletionItem item = new CompletionItem(member.name);
            item.setKind(CompletionItemKind.Field);
            item.setTextEdit(Either.forLeft(new TextEdit(range, member.name)));
            details(item, member.declaredType(), member.source);
            rank(item, CODE, NAME, member.type, member.source.own);
            String signature = member.declaredType() == null ? member.name : member.declaredType() + " " + member.name;
            document(item, "```crml\n" + signature + "\n```\n\nMember of class "
                + (member.memberOf == null ? owner.cls.name : member.memberOf), member.source);
            items.add(item);
            pathOn(member);
        }
    }

    /**
     * Where the word typed is the whole name of an object, its members too,
     * after a dot ({@code p1.inlet} for {@code p1}), and {@code element} if it
     * is a set; so a path goes on without typing the dot first. If the word
     * only starts the name of such an object, the list is incomplete instead:
     * the client asks again as the name is typed.
     */
    private void pathOn(ScopeSnapshot.Declaration object) {
        if (object.cls == null || object.cls.members().isEmpty() || context.quoted()) return;
        String word = context.prefix;
        if (!object.name.equals(word)) {
            if (object.name.regionMatches(true, 0, word, 0, word.length())) incomplete = true;
            return;
        }
        for (ScopeSnapshot.Declaration member : object.cls.members()) {
            String path = object.name + MEMBER_TRIGGER + member.name;
            CompletionItem item = new CompletionItem(path);
            item.setKind(CompletionItemKind.Field);
            item.setTextEdit(Either.forLeft(new TextEdit(range, path)));
            details(item, member.declaredType(), member.source);
            rank(item, CODE, NAME, member.type, member.source.own);
            String signature = member.declaredType() == null ? member.name : member.declaredType() + " " + member.name;
            document(item, "```crml\n" + signature + "\n```\n\nMember of class "
                + (member.memberOf == null ? object.cls.name : member.memberOf), member.source);
            items.add(item);
        }
        if (object.set) {
            String path = object.name + MEMBER_TRIGGER + "element";
            CompletionItem item = new CompletionItem(path);
            item.setKind(CompletionItemKind.Keyword);
            item.setTextEdit(Either.forLeft(new TextEdit(range, path)));
            rank(item, CODE, AFTER_NAME, null, true);
            items.add(item);
        }
    }

    private void constant(String value, String type) {
        CompletionItem item = new CompletionItem(value);
        item.setKind(CompletionItemKind.Constant);
        item.setTextEdit(Either.forLeft(new TextEdit(range, value)));
        if (support.labelDetails) {
            CompletionItemLabelDetails details = new CompletionItemLabelDetails();
            details.setDetail(": " + type);
            item.setLabelDetails(details);
        } else {
            item.setDetail(type);
        }
        rank(item, VOCABULARY, VALUE_WORD, type, true);
        items.add(item);
    }

    /**
     * A model or library to depend on.
     *
     * @param union with the {@code union} that must follow it: not in {@code flatten { … }}
     */
    private void dependency(Root root, boolean union) {
        CompletionItem item = new CompletionItem(root.name);
        item.setKind(CompletionItemKind.Module);
        item.setTextEdit(Either.forLeft(new TextEdit(range, union ? root.name + " union " : root.name)));
        if (support.labelDetails) {
            CompletionItemLabelDetails details = new CompletionItemLabelDetails();
            details.setDescription(root.kind);
            item.setLabelDetails(details);
        } else {
            item.setDetail(root.kind);
        }
        rank(item, CODE, NAME, null, true);
        String id = String.valueOf(documentation.size());
        documentation.put(id, "```crml\n" + root.kind + " " + root.name + "\n```"
            + (root.documentation == null ? "" : "\n\n" + root.documentation));
        item.setData(id);
        items.add(item);
    }

    private void form(Form form) {
        List<String> snippet = new ArrayList<>();
        List<String> plain = new ArrayList<>();
        int stop = 0;
        for (String part : form.parts) {
            if (part.startsWith("$")) {
                snippet.add("${" + (++stop) + ":" + part.substring(1) + "}");
                plain.add(part.substring(1));
            } else {
                snippet.add(part);
                plain.add(part);
            }
        }
        CompletionItem item = new CompletionItem(form.label);
        item.setKind(CompletionItemKind.Snippet);
        item.setFilterText(form.keyword);
        insert(item, String.join(" ", snippet), String.join(" ", plain));
        rank(item, CONSTRUCT, 0, null, true);
        items.add(item);
    }

    /**
     * The keywords the grammar allows, but those an item of its own already
     * proposes; as a template if they start one: a built-in type where a
     * declaration starts, {@code model}, {@code library}, {@code class}.
     */
    private void keywords(Set<String> covered) {
        for (CompletionItem keyword : KeywordCompletion.at(document, document.positions.positionOfOffset(context.end))) {
            String word = keyword.getLabel();
            if (covered.contains(word)) continue;
            // After a dot only a member or element: the parser, recovering, may expect more.
            if (context.place == CompletionContext.Place.MEMBER && !"element".equals(word)) continue;
            keyword.setTextEdit(Either.forLeft(new TextEdit(range, word)));
            if (templates()) {
                if (keyword.getKind() == CompletionItemKind.Class && context.declaration) {
                    declarationTemplate(keyword, word, VALUE);
                } else if (BLOCK_KEYWORDS.contains(word)) {
                    blockTemplate(keyword, word, "class".equals(word) ? DEFAULT_ROOT_NAME : rootName);
                } else if (OPERATOR_WORD.equals(word)) {
                    operatorTemplate(keyword);
                } else if (TEMPLATE_WORD.equals(word)) {
                    templateTemplate(keyword);
                }
            }
            if (keyword.getKind() == CompletionItemKind.Class && parameters()) parameterTemplate(keyword, word);
            int tier = constructOr(keyword, VOCABULARY);
            rank(keyword, tier, tier == VOCABULARY ? KEYWORD_WORD : 0, null, true);
            items.add(keyword);
            // Where an operator can be declared it can be named too; after 'is' it is named already.
            if (OPERATOR_WORD.equals(word) && templates() && context.declaration) namedOperatorTemplate();
        }
    }

    // ---------------------------------------------------------------------
    // Declaration headers
    // ---------------------------------------------------------------------

    /** {@code =}, which starts the definition: inserted with a space, then completion is asked for again, for the value. */
    private void equalsSign() {
        CompletionItem item = new CompletionItem("=");
        item.setKind(CompletionItemKind.Keyword);
        item.setTextEdit(Either.forLeft(new TextEdit(range, "= ")));
        item.setDetail("the definition follows");
        item.setCommand(new Command("Suggest", TRIGGER_SUGGEST));
        rank(item, GRAMMAR, 0, null, true);
        items.add(item);
    }

    /**
     * The punctuation the grammar expects next that ends or opens a part:
     * {@code ;} {@code ,} {@code ]} {@code )} {@code }} and {@code {}. Not
     * where a value starts, where brackets start a value instead, nor after a
     * dot. A {@code {} that opens a model or class body inserts the block; one
     * that can only be closed again, the empty set of a type, inserts {@code {}}.
     * Only marks that fit are offered: the parser's expectations are approximate.
     */
    private void punctuation() {
        if (context.place == CompletionContext.Place.VALUE || context.place == CompletionContext.Place.MEMBER) return;
        // A word being typed is completed, not replaced by a mark; after a whole one, see afterWord.
        if (!context.prefix.isEmpty()) return;
        String before = document.text.substring(0, context.start);
        for (Punctuation mark : PUNCTUATION) {
            if (!context.expected.contains(mark.type)) continue;
            String text = mark.text;
            String detail = mark.detail;
            boolean body = false;
            if (mark.type == LEFT_BRACE) {
                body = context.place == CompletionContext.Place.DEPENDENCY
                    || BODY_OPENERS.contains(CompletionContext.lastTokenType(before));
                if (!body && !KeywordCompletion.viable(before + text)) {
                    // A brace only closed again: the empty set of a type.
                    text = "{}";
                    detail = "a set of the type";
                }
            }
            // The parser's expectations are approximate: the mark must fit.
            if (!body && !KeywordCompletion.viable(before + text)) continue;
            CompletionItem item = new CompletionItem(text);
            item.setKind(CompletionItemKind.Keyword);
            item.setTextEdit(Either.forLeft(new TextEdit(range, text)));
            item.setDetail(detail);
            if (body && templates()) {
                item.setKind(CompletionItemKind.Snippet);
                template(item, "{\n\t$0\n};", " … };", "{\n  …\n};");
            }
            boolean operator = mark.type == LEFT_BRACKET && CompletionContext.lastTokenType(before) == OPERATOR_TOKEN;
            if (operator && templates()) operatorRest(item);
            // The bracket alone: the result type is completed next.
            else if (operator) item.setCommand(new Command("Suggest", TRIGGER_SUGGEST));
            rank(item, constructOr(item, GRAMMAR), 0, null, true);
            items.add(item);
            // Operator |, where an element starts: the operator may be named first.
            if (operator && templates() && context.expected.contains(crmlLexer.IDENT)) namedOperatorRest();
        }
    }

    /** Makes the {@code [} after {@code Operator} insert the rest of the operator, as its template does. */
    private void operatorRest(CompletionItem item) {
        item.setKind(CompletionItemKind.Snippet);
        template(item, operatorSnippet(1), " … ] '…' … = …;", operatorShown());
    }

    /** After {@code Operator}, the rest of a named operator: {@code f is Operator [ … ] … = …;}. */
    private void namedOperatorRest() {
        CompletionItem item = new CompletionItem(OPERATOR_NAME + " is " + OPERATOR_WORD);
        item.setKind(CompletionItemKind.Snippet);
        template(item, "${1:" + OPERATOR_NAME + "} is " + OPERATOR_WORD + " " + operatorSnippet(2), OPERATOR_SHAPE,
            OPERATOR_NAME + " is " + OPERATOR_WORD + " " + operatorShown());
        rank(item, CONSTRUCT, 0, null, true);
        items.add(item);
    }

    /**
     * After {@code model}, {@code library} or {@code package} at the start of
     * the file: the name, the file's by convention, with the body if the
     * line ends there ({@code Name is { … };}).
     */
    private void rootName() {
        if (!context.prefix.isEmpty() || context.quoted() || !context.expected.contains(crmlLexer.IDENT)) return;
        if (!DEFINITION_TYPES.contains(CompletionContext.lastTokenType(document.text.substring(0, context.start)))) return;
        CompletionItem item = new CompletionItem(rootName);
        item.setKind(CompletionItemKind.Module);
        item.setTextEdit(Either.forLeft(new TextEdit(range, rootName)));
        item.setDetail("the name of the file");
        if (templates()) {
            item.setKind(CompletionItemKind.Snippet);
            template(item, "${1:" + escape(rootName) + "} is {\n\t$0\n};", " is { … };",
                rootName + " is {\n  …\n};");
        }
        rank(item, CODE, NAME, null, true);
        items.add(item);
    }

    /** A new quoted keyword of the operator or template being declared, to name. */
    private void userKeyword() {
        CompletionItem item = new CompletionItem("'" + KEYWORD_NAME + "'");
        item.setKind(CompletionItemKind.Snippet);
        item.setFilterText("'");
        insert(item, "'${1:" + KEYWORD_NAME + "}'", "'" + KEYWORD_NAME + "'");
        if (support.labelDetails) {
            CompletionItemLabelDetails details = new CompletionItemLabelDetails();
            details.setDescription("new keyword");
            item.setLabelDetails(details);
        }
        item.setDetail("a quoted keyword of the operator, e.g. 'during'");
        rank(item, GRAMMAR, 0, null, true);
        items.add(item);
    }

    /** True if a type starts a parameter: in an operator header, for clients that take snippets. */
    private boolean parameters() {
        return support.snippets && context.header && context.place == CompletionContext.Place.TYPE;
    }

    /** Makes the item of a type insert a parameter of that type: {@code Boolean ${name}}. */
    private void parameterTemplate(CompletionItem item, String type) {
        item.setInsertTextFormat(InsertTextFormat.Snippet);
        item.setTextEdit(Either.forLeft(new TextEdit(range, escape(type) + " ${1:" + VARIABLE_NAME + "}")));
        if (support.labelDetails) {
            CompletionItemLabelDetails details = item.getLabelDetails() == null
                ? new CompletionItemLabelDetails() : item.getLabelDetails();
            details.setDetail(" …");
            item.setLabelDetails(details);
        }
    }

    // ---------------------------------------------------------------------
    // Templates
    // ---------------------------------------------------------------------

    /** True if templates can be inserted: the client takes snippets, and nothing follows on the line. */
    private boolean templates() {
        return support.snippets && context.lineEnds && !context.quoted();
    }

    /** Makes the item of a type insert a declaration of that type: {@code Boolean ${name} is ${value};}. */
    private void declarationTemplate(CompletionItem item, String type, String value) {
        String snippet = escape(type) + " ${1:" + VARIABLE_NAME + "} is ${2:" + escape(value) + "};$0";
        String shown = type + " " + VARIABLE_NAME + " is " + value + ";";
        template(item, snippet, " … is …;", shown);
    }

    /** Makes the item of a keyword insert the block it starts: {@code model ${Name} is { … };}. */
    private void blockTemplate(CompletionItem item, String keyword, String name) {
        String snippet = keyword + " ${1:" + escape(name) + "} is {\n\t$0\n};";
        String shown = keyword + " " + name + " is {\n  …\n};";
        item.setKind(CompletionItemKind.Snippet);
        template(item, snippet, " … is { … };", shown);
    }

    /**
     * Makes the item of {@code Operator} insert a whole operator, with its
     * result type, a keyword, a parameter and its value:
     * {@code Operator [ Real ] 'keyword' Real x = value;}, the types chosen
     * from {@link #OPERATOR_TYPES}. After
     * {@code Operator f is}, the same text completes the named form.
     */
    private void operatorTemplate(CompletionItem item) {
        item.setKind(CompletionItemKind.Snippet);
        template(item, OPERATOR_WORD + " " + operatorSnippet(1), OPERATOR_SHAPE,
            OPERATOR_WORD + " " + operatorShown());
    }

    /** A named operator, as an item of its own: {@code Operator f is Operator [ Real ] 'keyword' Real x = value;}. */
    private void namedOperatorTemplate() {
        CompletionItem item = new CompletionItem(NAMED_OPERATOR);
        item.setKind(CompletionItemKind.Snippet);
        item.setFilterText(OPERATOR_WORD);
        String snippet = OPERATOR_WORD + " ${1:" + OPERATOR_NAME + "} is " + OPERATOR_WORD + " " + operatorSnippet(2);
        template(item, snippet, " is " + OPERATOR_WORD + OPERATOR_SHAPE,
            OPERATOR_WORD + " " + OPERATOR_NAME + " is " + OPERATOR_WORD + " " + operatorShown());
        rank(item, CONSTRUCT, 0, null, true);
        items.add(item);
    }

    /** The rest of an operator after the word, its tab stops numbered from {@code first}. */
    private static String operatorSnippet(int first) {
        return "[ " + typeChoice(first) + " ] '${" + (first + 1) + ":" + KEYWORD_NAME + "}' " + typeChoice(first + 2)
            + " ${" + (first + 3) + ":" + PARAMETER_NAME + "} = ${" + (first + 4) + ":" + VALUE + "};$0";
    }

    /** A tab stop that offers the built-in types: {@code ${1|Real,Integer,…,Boolean|}}; any type can be typed over it. */
    private static String typeChoice(int stop) {
        return "${" + stop + "|" + String.join(",", OPERATOR_TYPES) + "|}";
    }

    private static String operatorShown() {
        String type = OPERATOR_TYPES.get(0);
        return "[ " + type + " ] '" + KEYWORD_NAME + "' " + type + " " + PARAMETER_NAME + " = " + VALUE + ";";
    }

    /**
     * Makes the item of {@code Template} insert a whole template, with a
     * keyword, a parameter and its value: {@code Template 'keyword' x = value;}.
     * A template is an operator from Booleans to a Boolean: it has no name,
     * and neither it nor its parameters have a type written.
     */
    private void templateTemplate(CompletionItem item) {
        item.setKind(CompletionItemKind.Snippet);
        String snippet = TEMPLATE_WORD + " '${1:" + KEYWORD_NAME + "}' ${2:" + PARAMETER_NAME + "} = ${3:" + VALUE + "};$0";
        template(item, snippet, " '…' … = …;",
            TEMPLATE_WORD + " '" + KEYWORD_NAME + "' " + PARAMETER_NAME + " = " + VALUE + ";");
    }

    /**
     * Inserts the snippet; the label stays, so items are still chosen by
     * type or keyword, and the shape of the template follows it.
     */
    private void template(CompletionItem item, String snippet, String shape, String shown) {
        item.setInsertTextFormat(InsertTextFormat.Snippet);
        item.setTextEdit(Either.forLeft(new TextEdit(range, snippet)));
        if (support.labelDetails) {
            CompletionItemLabelDetails details = item.getLabelDetails() == null
                ? new CompletionItemLabelDetails() : item.getLabelDetails();
            details.setDetail(shape);
            item.setLabelDetails(details);
        }
        item.setDetail(shown);
    }

    // ---------------------------------------------------------------------

    private void insert(CompletionItem item, String snippet, String plain) {
        if (support.snippets) {
            item.setInsertTextFormat(InsertTextFormat.Snippet);
            item.setTextEdit(Either.forLeft(new TextEdit(range, snippet)));
        } else {
            item.setInsertTextFormat(InsertTextFormat.PlainText);
            item.setTextEdit(Either.forLeft(new TextEdit(range, plain)));
        }
    }

    /** The type after the label and where it is declared, or both in the detail if the client has no label details. */
    private void details(CompletionItem item, String type, ScopeSnapshot.Source source) {
        String from = source.own ? null : source.root;
        if (support.labelDetails) {
            CompletionItemLabelDetails details = new CompletionItemLabelDetails();
            details.setDetail(type == null ? null : ": " + type);
            details.setDescription(from);
            item.setLabelDetails(details);
        } else {
            String detail = (type == null ? "" : type) + (from == null ? "" : (type == null ? "" : " · ") + from);
            if (!detail.isEmpty()) item.setDetail(detail);
        }
    }

    /**
     * Sorts by tier: what comes from the code, the constructs of the
     * language, its words, the tokens of the grammar. Within a tier, the
     * items of the type declared come first, then by the order within the
     * tier (in the code's: operators continuing a value, other operators,
     * names; in the words': values, keywords), then the document's own
     * before those of libraries, then by label.
     *
     * <p>One exception: where an element of a library starts, operators,
     * templates and classes come first ({@link #LIBRARY_ELEMENTS}).
     *
     * <p>The client keeps this order for what matches equally well: once a
     * word is typed, how well an item matches it comes first.
     */
    private void rank(CompletionItem item, int tier, int order, String type, boolean own) {
        int leading = inLibrary && context.declaration ? LIBRARY_ELEMENTS.indexOf(item.getLabel()) : -1;
        if (leading >= 0) {
            tier = LIBRARY_ELEMENT;
            order = leading;
        }
        boolean mismatch = context.expectedType != null && type != null && !context.expectedType.equals(type);
        item.setSortText(tier + (mismatch ? "1" : "0") + order + (own ? "0" : "1") + item.getLabel().toLowerCase());
    }

    /** The constructs' tier for an item a template inserts the whole of, else {@code tier}. */
    private static int constructOr(CompletionItem item, int tier) {
        return item.getInsertTextFormat() == InsertTextFormat.Snippet ? CONSTRUCT : tier;
    }

    /** Leaves the documentation for completionItem/resolve: the item carries its id. */
    private void document(CompletionItem item, String signature, ScopeSnapshot.Source source) {
        StringBuilder text = new StringBuilder(signature);
        if (source.documentation != null) text.append("\n\n").append(source.documentation);
        if (!source.own && source.root != null) text.append("\n\nFrom ").append(source.root);
        String id = String.valueOf(documentation.size());
        documentation.put(id, text.toString());
        item.setData(id);
    }

    /** The documentation as the client can show it. */
    public static Either<String, MarkupContent> documentation(String markdown, ClientSupport support) {
        if (support.markdown) return Either.forRight(new MarkupContent(MarkupKind.MARKDOWN, markdown));
        return Either.forLeft(markdown.replace("```crml\n", "").replace("\n```", ""));
    }

    /** Escapes the characters that have a meaning in a snippet. */
    static String escape(String text) {
        return text.replace("\\", "\\\\").replace("$", "\\$").replace("}", "\\}");
    }
}
