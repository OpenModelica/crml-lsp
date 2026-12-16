package org.openmodelica.crml.lsp.document;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.eclipse.lsp4j.Position;
import org.junit.jupiter.api.Test;

/** Positions between code points and UTF-16. */
class PositionsTest {
    @Test
    void convertsCodePointsToUtf16AcrossLineBreaks() {
        Positions positions = new Positions("/* 😀 */\r\nx\ry");
        assertEquals(new Position(0, 8), positions.position(7)); // after the comment: the emoji counts twice
        assertEquals(new Position(1, 0), positions.position(9)); // x, after \r\n
        assertEquals(new Position(2, 0), positions.position(11)); // y, after \r
        assertEquals(10, positions.offset(new Position(1, 0)));
        assertEquals(11, positions.offset(new Position(1, 99))); // clamped to the end of line 1
    }
}
