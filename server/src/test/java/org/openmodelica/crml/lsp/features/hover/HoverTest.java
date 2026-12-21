package org.openmodelica.crml.lsp.features.hover;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.lsp4j.Hover;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;
import org.junit.jupiter.api.Test;
import org.openmodelica.crml.lsp.Samples;
import org.openmodelica.crml.lsp.analysis.Analyzer;
import org.openmodelica.crml.lsp.document.ParsedDocument;

/** What hovering shows. */
class HoverTest {
    private static final Analyzer ANALYZER = new Analyzer();

    static final String SPEED = String.join("\n",
        "model Speed is ETL union {",
        "  // The measured speed, in m/s.",
        "  Real v is external;",
        "  Real {} limits is {6.0, 8.0};",
        "  Boolean fast is v > 6.0;",
        "  Boolean c is fast 'implies' (v > 8.0);",
        "};");

    @Test
    void showsTheDeclarationOfAReferencedVariable() {
        String hover = hover(SPEED, 4, 18); // v in v > 6.0
        assertTrue(hover.startsWith("```crml\nReal v\n```"), hover);
        assertTrue(hover.contains("The measured speed, in m/s."), hover);
    }

    @Test
    void showsTheInferredTypeOfAnExpression() {
        assertEquals("```crml\nBoolean\n```\n\nType of the expression", hover(SPEED, 4, 20)); // >
        assertTrue(hover(SPEED, 3, 11).startsWith("```crml\nReal {} limits\n```"), hover(SPEED, 3, 11));
    }

    @Test
    void showsTheOperatorOfACall() {
        assertEquals("```crml\nTemplate b1 'implies' b2\n```\n\nLogical inference\n\nFrom ETL",
            hover(SPEED, 5, 22)); // 'implies'
    }

    @Test
    void showsTheOperatorAtEachOfItsKeywords() {
        String text = String.join("\n",
            "model Ticks is ETL union {",
            "  Clock C1 is external;",
            "  Period P1 is external;",
            "  Integer i_count_ticks_of_c1_inside_p1 is 'count' C1 'inside' P1;",
            "};");
        String count = "```crml\nOperator [ Integer ] 'count' Clock C 'inside' Period P\n```";
        assertTrue(hover(text, 3, 44).startsWith(count), hover(text, 3, 44)); // 'count'
        assertTrue(hover(text, 3, 55).startsWith(count), hover(text, 3, 55)); // 'inside'
        assertTrue(hover(text, 3, 52).startsWith("```crml\nClock C1\n```"), hover(text, 3, 52)); // C1
    }

    @Test
    void showsNothingInCommentsAndBetweenTokens() {
        assertEquals(null, hover(SPEED, 1, 8));
        assertEquals(null, hover(SPEED, 4, 19)); // the blank between v and >
    }


    @Test
    void showsEachSegmentOfAPathOnItsOwn() {
        assertHover("```crml\nPump p1\n```", range(9, 15, 9, 17), hoverAt(Samples.MEMBERS, 9, 16)); // p1
        assertHover("```crml\nValve inlet\n```\n\nMember of class Pump", range(9, 18, 9, 23), hoverAt(Samples.MEMBERS, 9, 20)); // inlet
        assertHover("```crml\nBoolean open\n```\n\nMember of class Valve", range(9, 24, 9, 28), hoverAt(Samples.MEMBERS, 9, 26)); // open
        assertEquals(null, hoverAt(Samples.MEMBERS, 9, 17)); // the dot between p1 and inlet
    }

    @Test
    void showsThatAPathThroughASetIsASet() {
        String text = String.join("\n",
            "model Plant is {",
            "  class Pump is {",
            "    Boolean cav is external;",
            "  };",
            "  class Station is {",
            "    Pump {} pumps is external;",
            "  };",
            "  Station s is external;",
            "  Boolean {} c is s.pumps.cav;",
            "};");
        assertHover("```crml\nBoolean cav\n```\n\nMember of class Pump\n\nThe path is a set: `Boolean {}`",
            range(8, 26, 8, 29), hoverAt(text, 8, 27)); // cav
    }

    @Test
    void showsATypeDeclarationWithoutTheModelAroundIt() {
        assertHover("```crml\ntype Pressure is Quantity (SIUnit = \"Pa\")\n```\n\nPressures, in pascals.",
            range(11, 2, 11, 44), hoverAt(Samples.MEMBERS, 11, 9)); // Pressure
        assertHover("```crml\nSIUnit = \"Pa\"\n```\n\nParameter of type Pressure",
            range(11, 29, 11, 42), hoverAt(Samples.MEMBERS, 11, 31)); // SIUnit
    }

    @Test
    void showsTheModelAtItsNameOnly() {
        assertHover("```crml\nmodel Members\n```", range(0, 6, 0, 13), hoverAt(Samples.MEMBERS, 0, 8));
        assertEquals(null, hoverAt(Samples.MEMBERS, 0, 17)); // {
        assertEquals(null, hoverAt(Samples.MEMBERS, 3, 3)); // ; of class Valve
    }

    private static void assertHover(String text, Range range, Hover hover) {
        assertNotNull(hover, "no hover");
        assertEquals(text, hover.getContents().getRight().getValue());
        assertEquals(range, hover.getRange());
    }

    private static Range range(int startLine, int startCharacter, int endLine, int endCharacter) {
        return new Range(new Position(startLine, startCharacter), new Position(endLine, endCharacter));
    }

    /** The hover text at a line and character of a text, or null. */
    private static String hover(String text, int line, int character) {
        Hover hover = hoverAt(text, line, character);
        return hover == null ? null : hover.getContents().getRight().getValue();
    }

    /** The hover at a line and character of a text, or null. */
    private static Hover hoverAt(String text, int line, int character) {
        String uri = "file:///test/Document.crml";
        try {
            return ANALYZER.hover(uri, ParsedDocument.parse(text), new Position(line, character), true);
        } finally {
            ANALYZER.close(uri);
        }
    }
}
