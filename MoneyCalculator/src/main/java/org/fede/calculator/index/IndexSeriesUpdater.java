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

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Fetches the current quote of a series and writes it as the value of the
 * current month in {@code <repo>/index/<series>.json}. The month is updated if
 * present and appended otherwise, history is never touched.
 *
 * @author fede
 */
public class IndexSeriesUpdater {

    public enum Action {
        UPDATED, APPENDED
    }

    public record Result(
            String series,
            YearMonth month,
            String source,
            Action action,
            Optional<String> oldValue,
            String newValue,
            Path target,
            boolean written) {

    }

    private static final Pattern SERIES_NAME = Pattern.compile("[\\w.\\-]+");

    private static final TypeReference<Map<String, QuoteSource.Config>> SOURCES_TR = new TypeReference<>() {
    };

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private final Path repo;
    private final Map<String, QuoteSource.Config> sources;
    private final HttpClient client;

    public IndexSeriesUpdater(Path repo, Map<String, QuoteSource.Config> sources, HttpClient client) {
        this.repo = repo;
        this.sources = sources;
        this.client = client;
    }

    /**
     * Reads {@code sources.json}, in file order. A missing file means no
     * sources.
     */
    public static Map<String, QuoteSource.Config> loadSources(Path file) throws IOException {
        if (!Files.exists(file)) {
            return Map.of();
        }
        return MAPPER.readValue(Files.readString(file), SOURCES_TR);
    }

    /**
     * @param manualValue when present it is written instead of fetching a
     * quote.
     */
    public Result update(String series, LocalDate date, Optional<BigDecimal> manualValue, boolean dryRun)
            throws IOException, InterruptedException {

        if (!SERIES_NAME.matcher(series).matches()) {
            throw new IllegalArgumentException("Invalid series name: " + series);
        }
        final var target = this.repo.resolve("index").resolve(series + ".json");
        if (!Files.exists(target)) {
            throw new IOException("missing target file: " + target);
        }

        final BigDecimal value;
        final String sourceDescription;
        if (manualValue.isPresent()) {
            value = manualValue.get();
            sourceDescription = "manual";
        } else {
            final var config = this.sources.get(series);
            if (config == null) {
                throw new IllegalArgumentException("No quote source configured for " + series);
            }
            final var source = config.toSource();
            value = QuoteExtractors.extract(source, this.fetchJson(source.url()));
            sourceDescription = source.url();
        }

        final var ym = YearMonth.from(date);
        final var original = Files.readString(target);
        final var oldValue = IndexFileEditor.findExistingValue(original, ym);

        final String valueText;
        final String updated;
        final Action action;
        if (oldValue.isPresent()) {
            valueText = IndexFileEditor.format(value, IndexFileEditor.decimalPlaces(oldValue.get()));
            updated = IndexFileEditor.replaceValue(original, ym, valueText);
            action = Action.UPDATED;
        } else {
            valueText = IndexFileEditor.format(value, IndexFileEditor.decimalPlacesForAppend(original));
            updated = IndexFileEditor.appendEntry(original, ym, valueText);
            action = Action.APPENDED;
        }

        if (!MAPPER.readTree(updated).isArray()) {
            throw new IllegalStateException("Updated file is not a JSON array");
        }

        if (!dryRun) {
            Files.writeString(target, updated);
        }
        return new Result(series, ym, sourceDescription, action, oldValue, valueText, target, !dryRun);
    }

    private JsonNode fetchJson(String url) throws IOException, InterruptedException {
        final var request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json")
                .header("User-Agent", "mc-update-index-series/1.0")
                .GET()
                .build();
        final var response = this.client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new IOException("Could not read %s: HTTP %d".formatted(url, response.statusCode()));
        }
        return MAPPER.readTree(response.body());
    }
}
