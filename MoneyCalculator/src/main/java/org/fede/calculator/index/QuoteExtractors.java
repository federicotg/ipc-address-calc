/*
 * Copyright (C) 2026 fede
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.fede.calculator.index;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/**
 * Reads a price out of the JSON returned by each kind of {@link QuoteSource}.
 * The JSON must have been parsed with big decimals for floats so no precision
 * is lost on the way.
 *
 * @author fede
 */
public final class QuoteExtractors {

    private static final List<String> LSE_KEYS = List.of(
            "lastprice", "lastPrice", "last", "price", "midPrice", "close", "previousClose");

    private static final List<String> YAHOO_KEYS = List.of(
            "regularMarketPrice", "previousClose", "chartPreviousClose");

    private QuoteExtractors() {
    }

    public static BigDecimal extract(QuoteSource source, JsonNode payload) {
        return switch (source) {
            case QuoteSource.YahooChart y ->
                yahooChart(payload, y.currency());
            case QuoteSource.LseAllData _ ->
                lseAllData(payload);
            case QuoteSource.JsonPath j ->
                jsonPath(payload, j.path());
        };
    }

    public static BigDecimal yahooChart(JsonNode payload, String expectedCurrency) {
        final var results = payload.path("chart").path("result");
        if (!results.isArray() || results.isEmpty()) {
            throw new IllegalArgumentException("Could not find Yahoo chart result");
        }
        final var meta = results.path(0).path("meta");
        if (!meta.isObject()) {
            throw new IllegalArgumentException("Could not find Yahoo chart metadata");
        }
        final var currency = meta.path("currency").asString(null);
        if (expectedCurrency != null && !expectedCurrency.equals(currency)) {
            throw new IllegalArgumentException(
                    "Yahoo quote currency mismatch: expected %s, got %s".formatted(expectedCurrency, currency));
        }
        for (var key : YAHOO_KEYS) {
            final var value = decimalFrom(meta.path(key));
            if (value.isPresent()) {
                return value.get();
            }
        }
        throw new IllegalArgumentException("Could not find a recognized price field in Yahoo response");
    }

    public static BigDecimal lseAllData(JsonNode payload) {
        for (var node : walk(payload)) {
            if (!node.isObject()) {
                continue;
            }
            for (var key : LSE_KEYS) {
                final var value = decimalFrom(node.path(key));
                if (value.isPresent()) {
                    return value.get();
                }
            }
        }
        throw new IllegalArgumentException("Could not find a recognized price field in LSE response");
    }

    public static BigDecimal jsonPath(JsonNode payload, String path) {
        if (path == null || !path.startsWith("$.")) {
            throw new IllegalArgumentException("Unsupported JSON path: " + path);
        }
        final var parts = path.substring(2).split("\\.", -1);
        var node = payload;
        for (var part : parts) {
            if (part.isEmpty()) {
                throw new IllegalArgumentException("Unsupported JSON path: " + path);
            }
            if (!node.isObject() || !node.has(part)) {
                throw new IllegalArgumentException("Could not find JSON path segment: " + part);
            }
            node = node.path(part);
        }
        return decimalFrom(node).orElseThrow(()
                -> new IllegalArgumentException("JSON path did not resolve to a decimal value: " + path));
    }

    /**
     * Numbers and numeric strings (with optional thousands commas) are
     * accepted, anything else is "no value".
     */
    static Optional<BigDecimal> decimalFrom(JsonNode node) {
        if (node.isNumber()) {
            return Optional.of(node.decimalValue());
        }
        if (node.isString()) {
            final var cleaned = node.stringValue().strip().replace(",", "");
            if (cleaned.isEmpty()) {
                return Optional.empty();
            }
            try {
                return Optional.of(new BigDecimal(cleaned));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    private static List<JsonNode> walk(JsonNode root) {
        final var found = new ArrayList<JsonNode>();
        collect(root, found);
        return found;
    }

    private static void collect(JsonNode node, List<JsonNode> found) {
        found.add(node);
        if (node.isObject() || node.isArray()) {
            for (var child : node.values()) {
                collect(child, found);
            }
        }
    }
}
