package org.fede.calculator.index;

import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class QuoteExtractorsTest {

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private static JsonNode json(String text) {
        return MAPPER.readTree(text);
    }

    @Test
    void yahooReadsRegularMarketPrice() {
        final var payload = json("""
                {"chart":{"result":[{"meta":{"currency":"EUR","regularMarketPrice":123.456,"previousClose":1}}]}}
                """);
        assertEquals(new BigDecimal("123.456"), QuoteExtractors.yahooChart(payload, "EUR"));
        assertEquals(new BigDecimal("123.456"), QuoteExtractors.yahooChart(payload, null));
    }

    @Test
    void yahooFallsBackToPreviousClose() {
        final var payload = json("""
                {"chart":{"result":[{"meta":{"currency":"USD","previousClose":9.5}}]}}
                """);
        assertEquals(new BigDecimal("9.5"), QuoteExtractors.yahooChart(payload, "USD"));
    }

    @Test
    void yahooRejectsCurrencyMismatch() {
        final var payload = json("""
                {"chart":{"result":[{"meta":{"currency":"GBp","regularMarketPrice":1.0}}]}}
                """);
        assertThrows(IllegalArgumentException.class, () -> QuoteExtractors.yahooChart(payload, "USD"));
    }

    @Test
    void yahooRejectsMissingResult() {
        assertThrows(IllegalArgumentException.class,
                () -> QuoteExtractors.yahooChart(json("{\"chart\":{\"result\":null}}"), null));
    }

    @Test
    void lseFindsNestedPriceInPreferenceOrder() {
        final var payload = json("""
                {"data":{"items":[{"close":"1,234.50","lastprice":99.9}]}}
                """);
        assertEquals(new BigDecimal("99.9"), QuoteExtractors.lseAllData(payload));
    }

    @Test
    void lseAcceptsNumericStringsWithCommas() {
        assertEquals(new BigDecimal("1234.50"), QuoteExtractors.lseAllData(json("{\"close\":\"1,234.50\"}")));
    }

    @Test
    void lseFailsWithoutKnownField() {
        assertThrows(IllegalArgumentException.class, () -> QuoteExtractors.lseAllData(json("{\"foo\":1}")));
    }

    @Test
    void jsonPathWalksObjects() {
        final var payload = json("{\"mep\":{\"al30\":{\"ci\":{\"price\":1450.75}}}}");
        assertEquals(new BigDecimal("1450.75"), QuoteExtractors.jsonPath(payload, "$.mep.al30.ci.price"));
    }

    @Test
    void jsonPathRejectsBadPaths() {
        final var payload = json("{\"a\":{\"b\":\"x\"}}");
        assertThrows(IllegalArgumentException.class, () -> QuoteExtractors.jsonPath(payload, "a.b"));
        assertThrows(IllegalArgumentException.class, () -> QuoteExtractors.jsonPath(payload, "$.a..b"));
        assertThrows(IllegalArgumentException.class, () -> QuoteExtractors.jsonPath(payload, "$.a.c"));
        assertThrows(IllegalArgumentException.class, () -> QuoteExtractors.jsonPath(payload, "$.a.b"));
    }

    @Test
    void dispatchesOnSourceType() {
        final var payload = json("{\"price\":5.5}");
        assertEquals(new BigDecimal("5.5"), QuoteExtractors.extract(new QuoteSource.LseAllData("u"), payload));
        assertEquals(new BigDecimal("5.5"), QuoteExtractors.extract(new QuoteSource.JsonPath("u", "$.price"), payload));
    }

    @Test
    void configBuildsSources() {
        assertEquals(new QuoteSource.YahooChart("u", "USD"),
                new QuoteSource.Config("yahoo_chart", "u", "USD", null).toSource());
        assertThrows(IllegalArgumentException.class, () -> new QuoteSource.Config("nope", "u", null, null).toSource());
        assertThrows(IllegalArgumentException.class, () -> new QuoteSource.Config("json_path", "u", null, null).toSource());
    }
}
