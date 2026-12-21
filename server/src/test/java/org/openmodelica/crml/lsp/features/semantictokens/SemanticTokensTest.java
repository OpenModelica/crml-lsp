package org.openmodelica.crml.lsp.features.semantictokens;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.openmodelica.crml.lsp.Samples;
import org.openmodelica.crml.lsp.document.ParsedDocument;

/** Highlighting from the server. */
class SemanticTokensTest {
    @Test
    void highlightsLikeTheVsCodeExtension() {
        String[] lines = Samples.SRI.split("\n", -1);
        List<Integer> data = SemanticTokensProvider.of(ParsedDocument.parse(Samples.SRI)).getData();
        List<String> tokens = new ArrayList<>();
        int line = 0;
        int character = 0;
        for (int i = 0; i < data.size(); i += 5) {
            character = data.get(i) == 0 ? character + data.get(i + 1) : data.get(i + 1);
            line += data.get(i);
            tokens.add(line + " " + SemanticTokensProvider.TOKEN_TYPES.get(data.get(i + 3)) + " "
                + lines[line].substring(character, character + data.get(i + 2)));
        }
        // The same expectations as editors/vscode/test/lexical.test.ts.
        assertEquals(List.of(
            "0 keyword model", "0 keyword is", "0 keyword union",
            "1 type Boolean", "1 keyword is", "1 keyword external",
            "2 type Real", "2 keyword is", "2 keyword external",
            "3 comment " + lines[3].substring(2),
            "4 type Boolean", "4 keyword is", "4 keyword and",
            "5 type Boolean", "5 keyword is", "5 userOperator 'during'", "5 userOperator 'ensure'",
            "7 keyword class", "7 keyword is",
            "8 type Real", "8 keyword is", "8 keyword external",
            "9 comment " + lines[9].substring(4),
            "10 type Boolean", "10 keyword is", "10 userOperator 'during'", "10 userOperator 'ensure'"), tokens);
    }
}
