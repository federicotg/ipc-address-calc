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
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import org.fede.calculator.money.series.SeriesReader;
import org.fede.calculator.report.Console;

/**
 * The {@code update-index} console command. Updates the current month of
 * several index series at once, one virtual thread per series.
 *
 * @author fede
 */
public class UpdateIndexSeries {

    public static final String DEFAULT_SOURCES
            = SeriesReader.APP_RESOURCES + ".codex/skills/update-index-series/references/sources.json";

    private final Console console;
    private final Supplier<HttpClient> clientSupplier;

    public UpdateIndexSeries(Console console, Supplier<HttpClient> clientSupplier) {
        this.console = console;
        this.clientSupplier = clientSupplier;
    }

    /**
     * Supported params: {@code series=A,B} (default: all configured),
     * {@code date=YYYY-MM-DD}, {@code value=123.45} (single series only),
     * {@code dry-run=true}, {@code sources=<path>}, {@code repo=<path>}.
     */
    public void run(Map<String, String> params) {
        try {
            final var repo = Path.of(params.getOrDefault("repo", SeriesReader.APP_RESOURCES));
            final var sources = IndexSeriesUpdater.loadSources(Path.of(params.getOrDefault("sources", DEFAULT_SOURCES)));
            final var date = Optional.ofNullable(params.get("date")).map(LocalDate::parse).orElseGet(LocalDate::now);
            final var dryRun = Boolean.parseBoolean(params.getOrDefault("dry-run", "false"));
            final var manual = Optional.ofNullable(params.get("value"))
                    .map(v -> new BigDecimal(v.strip().replace(",", "")));
            final List<IndexSeries> seriesList = Optional.ofNullable(params.get("series"))
                    .map(s -> Arrays.stream(s.split(","))
                    .map(String::strip)
                    .filter(x -> !x.isEmpty())
                    .map(IndexSeries::fromSeriesName)
                    .toList())
                    .orElseGet(() -> sources.keySet().stream()
                    .map(IndexSeries::fromSeriesName)
                    .toList());

            if (seriesList.isEmpty()) {
                console.appendLine("error: provide series=A,B or configure sources.json");
                return;
            }
            if (manual.isPresent() && seriesList.size() != 1) {
                console.appendLine("error: value= requires exactly one series");
                return;
            }

            // HttpClient is thread safe, but the supplier is lazy, so resolve it once here.
            final var updater = new IndexSeriesUpdater(repo, sources, this.clientSupplier.get());

            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                final var futures = seriesList.stream()
                        .map(series -> executor.submit(() -> updater.update(series, date, manual, dryRun)))
                        .toList();

                for (int i = 0; i < seriesList.size(); i++) {
                    try {
                        print(futures.get(i).get());
                    } catch (ExecutionException e) {
                        console.appendLine("series: " + seriesList.get(i).getSeriesName(),
                                "error: " + describe(e.getCause()),
                                "");
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            console.appendLine("error: interrupted");
        } catch (Exception e) {
            console.appendLine("error: " + describe(e));
        }
    }

    private void print(IndexSeriesUpdater.Result r) {
        console.appendLine("series: " + r.series().getSeriesName());
        console.appendLine("target_month: %d-%02d".formatted(r.month().getYear(), r.month().getMonthValue()));
        console.appendLine("source: " + r.source());
        console.appendLine("action: " + r.action().name().toLowerCase());
        r.oldValue().ifPresent(v -> console.appendLine("old_value: " + v));
        console.appendLine("new_value: " + r.newValue());
        if (r.written()) {
            console.appendLine("wrote: " + r.target());
        }
        console.appendLine("");
    }

    private static String describe(Throwable t) {
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }
}
