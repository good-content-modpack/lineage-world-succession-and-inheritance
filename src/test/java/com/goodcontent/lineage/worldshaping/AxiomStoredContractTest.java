package com.goodcontent.lineage.worldshaping;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class AxiomStoredContractTest {
    private static AxiomContracts.Build archive(Map<String, String> options) {
        return new AxiomContracts.Build("draft", "lineage-test", 2, 3, "", "world", Set.of("communal_archive"),
                Map.of("communal_archive", options), Map.of(), Map.of());
    }

    @Test void persistedConfigurationCannotRegenerateMissingFieldsAfterChecksum() {
        var complete = archive(Map.of());
        var root = JsonParser.parseString(new String(AxiomContracts.encode(complete), StandardCharsets.UTF_8)).getAsJsonObject();
        var configuration = root.getAsJsonObject("configuration");
        configuration.getAsJsonObject("communal_archive").remove("plaque");
        assertThrows(IllegalArgumentException.class, () -> AxiomContracts.decode(root.toString().getBytes(StandardCharsets.UTF_8)));
        configuration.remove("communal_archive");
        assertThrows(IllegalArgumentException.class, () -> AxiomContracts.decode(root.toString().getBytes(StandardCharsets.UTF_8)));
        assertEquals(complete, AxiomContracts.decode(AxiomContracts.encode(complete)));
    }

    @Test void rejectsMalformedUtf8ThatWouldDecodeToTheExpectedReplacementCharacter() {
        var value = archive(Map.of("plaque", "héritage \ufffd"));
        byte[] written = AxiomContracts.encode(value);
        byte[] replacement = "\ufffd".getBytes(StandardCharsets.UTF_8);
        int position = new String(written, StandardCharsets.ISO_8859_1).indexOf(new String(replacement, StandardCharsets.ISO_8859_1));
        assertTrue(position >= 0);
        byte[] invalid = new byte[written.length - 2];
        System.arraycopy(written, 0, invalid, 0, position);
        invalid[position] = (byte) 0x80;
        System.arraycopy(written, position + 3, invalid, position + 1, written.length - position - 3);
        var error = assertThrows(IllegalArgumentException.class, () -> AxiomContracts.decode(invalid));
        assertTrue(error.getMessage().contains("not valid UTF-8"));
        assertEquals(value, AxiomContracts.decode(written));
    }

    @Test void escapedBookPageSeparatorsPassButRawControlCharactersAndNonJsonEscapesDoNot() {
        var value = archive(Map.of("book1", "première page\nseconde page"));
        var encoded = new String(AxiomContracts.encode(value), StandardCharsets.UTF_8);
        assertTrue(encoded.contains("\\n"));
        assertEquals(value, AxiomContracts.decode(encoded.getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class,
                () -> AxiomContracts.decode(encoded.replace("\\n", "\n").getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class, () -> AxiomContracts.strictJson("{\"bad\\'key\":\"value\"}"));
        assertThrows(IllegalArgumentException.class, () -> AxiomContracts.strictJson("{\"key\":\"bad" + (char) 1 + "value\"}"));
        assertEquals("a\nb", AxiomContracts.strictJson("\"a\\u000ab\"").getAsString());
    }
}
