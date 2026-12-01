package org.fede.calculator.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class UpdateS2PricesTest {

    private static final String SAMPLE = """
            [
                {
                    "adjustment_strategy":"TIMES2PLUSIVA",
                    "name": "S2 56-60",
                    "amount": -479717,
                    "currency": "ARS",
                    "start": "2034-04",
                    "end": "2039-02",
                    "group": "Healthcare"
                },
                {
                    "adjustment_strategy":"TIMES2PLUSIVA",
                    "name": "S2 61+",
                    "amount": -604174,
                    "currency": "ARS",
                    "start": "2039-03",
                    "end": "2080-06",
                    "group": "Healthcare"
                }
            ]
            """;

    @Test
    void replacesNamedAmountPreservingFormatting() {
        final var updated = UpdateS2Prices.replaceAmount(SAMPLE, "S2 56-60", "-469390").orElseThrow();

        assertTrue(updated.contains("\"amount\": -469390"));
        assertTrue(updated.contains("\"amount\": -604174"));
        assertEquals(SAMPLE.indexOf("\"name\": \"S2 56-60\""), updated.indexOf("\"name\": \"S2 56-60\""));
    }

    @Test
    void returnsEmptyWhenNameMissing() {
        assertTrue(UpdateS2Prices.replaceAmount(SAMPLE, "S2 missing", "-1").isEmpty());
    }
}
