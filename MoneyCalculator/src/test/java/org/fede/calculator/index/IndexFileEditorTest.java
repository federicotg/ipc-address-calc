package org.fede.calculator.index;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class IndexFileEditorTest {

    private static final String SAMPLE = """
            [

                { "year": 2018, "month": 12, "value": 245.34 },

                { "year": 2026, "month":1, "value": 10.5 },
                { "year": 2026, "month":10, "value": 820.17 },
                { "year": 2026, "month": 11, "value": 786.42}

            ]
            """;

    @Test
    void findsExistingValueWithIrregularSpacing() {
        assertEquals(Optional.of("786.42"), IndexFileEditor.findExistingValue(SAMPLE, YearMonth.of(2026, 11)));
        assertEquals(Optional.of("10.5"), IndexFileEditor.findExistingValue(SAMPLE, YearMonth.of(2026, 1)));
        assertEquals(Optional.of("820.17"), IndexFileEditor.findExistingValue(SAMPLE, YearMonth.of(2026, 10)));
        assertEquals(Optional.empty(), IndexFileEditor.findExistingValue(SAMPLE, YearMonth.of(2026, 12)));
    }

    @Test
    void monthOneDoesNotMatchMonthTen() {
        final var text = "[ { \"year\": 2026, \"month\": 10, \"value\": 1.00 } ]";
        assertEquals(Optional.empty(), IndexFileEditor.findExistingValue(text, YearMonth.of(2026, 1)));
    }

    @Test
    void replaceTouchesOnlyTheValue() {
        final var updated = IndexFileEditor.replaceValue(SAMPLE, YearMonth.of(2026, 11), "790.00");
        assertEquals(SAMPLE.replace("786.42", "790.00"), updated);
    }

    @Test
    void replaceFailsWhenMonthIsMissing() {
        assertThrows(IllegalArgumentException.class,
                () -> IndexFileEditor.replaceValue(SAMPLE, YearMonth.of(2027, 1), "1.00"));
    }

    @Test
    void appendAddsEntryWithCommaAndKeepsFileValid() {
        final var updated = IndexFileEditor.appendEntry(SAMPLE, YearMonth.of(2026, 12), "801.10");
        assertEquals(Optional.of("801.10"), IndexFileEditor.findExistingValue(updated, YearMonth.of(2026, 12)));
        assertEquals(Optional.of("786.42"), IndexFileEditor.findExistingValue(updated, YearMonth.of(2026, 11)));
        assertEquals(5, JsonMapper.builder().build().readTree(updated).size());
    }

    @Test
    void appendToEmptyArrayHasNoComma() {
        final var updated = IndexFileEditor.appendEntry("[\n]\n", YearMonth.of(2026, 1), "1.00");
        assertEquals(1, JsonMapper.builder().build().readTree(updated).size());
    }

    @Test
    void decimalPlaces() {
        assertEquals(2, IndexFileEditor.decimalPlaces("786.42"));
        assertEquals(0, IndexFileEditor.decimalPlaces("786"));
        assertEquals(2, IndexFileEditor.decimalPlacesForAppend(SAMPLE));
        assertEquals(2, IndexFileEditor.decimalPlacesForAppend("[]"));
        assertEquals(4, IndexFileEditor.decimalPlacesForAppend("[ { \"year\": 1, \"month\": 1, \"value\": 1.2345 } ]"));
    }

    @Test
    void formatRoundsHalfUp() {
        assertEquals("1.01", IndexFileEditor.format(new BigDecimal("1.005"), 2));
        assertEquals("1", IndexFileEditor.format(new BigDecimal("0.5"), 0));
        assertEquals("1.1000", IndexFileEditor.format(new BigDecimal("1.1"), 4));
    }
}
