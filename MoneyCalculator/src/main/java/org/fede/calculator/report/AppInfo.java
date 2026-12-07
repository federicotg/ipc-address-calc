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
package org.fede.calculator.report;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.fede.calculator.index.IndexSeries;
import org.fede.calculator.index.IndexSeriesUpdater;
import org.fede.calculator.index.QuoteSource;
import org.fede.calculator.index.UpdateIndexSeries;
import org.fede.calculator.money.Currency;
import org.fede.calculator.money.ForeignExchanges;
import org.fede.calculator.money.series.SeriesReader;
import tools.jackson.core.type.TypeReference;

/**
 * Prints catalog metadata: series paths, descriptions, start months, update
 * URLs, and direct FX pairs.
 *
 * @author fede
 */
public class AppInfo {

    private static final int PATH_WIDTH = 38;
    private static final int DESC_WIDTH = 20;
    private static final int FROM_WIDTH = 10;

    private static final TypeReference<Map<Currency, List<SeenPrice>>> SEEN_PRICES_TR
            = new TypeReference<>() {
            };

    private final Console console;
    private final Format format;
    private final Series series;

    public AppInfo(Console console, Format format, Series series) {
        this.console = console;
        this.format = format;
        this.series = series;
    }

    public void print() {
        final var sources = loadSources();

        this.console.appendLine(this.format.title("Index series"));
        this.printHeader(true);
        Arrays.stream(IndexSeries.values())
                .forEach(s -> this.printRow(
                s.getResourceName(),
                s.getDisplayName(),
                this.fromIndex(s),
                Optional.ofNullable(sources.get(s.getSeriesName())).map(QuoteSource.Config::url)));

        this.console.appendLine(this.format.title("Income series"));
        this.printHeader(false);
        Arrays.stream(IncomeSeries.values())
                .forEach(s -> this.printRow(
                s.getResourceName(),
                s.getDescription(),
                this.fromMoney(s.getResourceName()),
                Optional.empty()));

        this.console.appendLine(this.format.title("Savings series"));
        this.printHeader(false);
        Arrays.stream(SavingsSeries.values())
                .forEach(s -> this.printRow(
                s.getResourceName(),
                s.getDescription(),
                this.fromMoney(s.getResourceName()),
                Optional.empty()));

        this.console.appendLine(this.format.title("Spending series"));
        this.printHeader(false);
        Arrays.stream(SpendingSeries.values())
                .forEach(this::printSpending);

        this.console.appendLine(this.format.title("Direct FX pairs"));
        ForeignExchanges.directExchangePairs()
                .forEach(p -> this.console.appendLine(
                "  " + p.first().name() + " ↔ " + p.second().name()));
    }

    private void printSpending(SpendingSeries s) {
        final Optional<YearMonth> from;
        final String path;
        if (s == SpendingSeries.INVESTMENTS) {
            path = s.getResourceName() + " (computed)";
            from = Optional.of(this.series.investingExpenses().getFrom());
        } else if (s == SpendingSeries.UNCLASSIFIED) {
            path = s.getResourceName() + " (computed)";
            from = Optional.of(this.series.realOtherExpenses().getFrom());
        } else {
            path = s.getResourceName();
            from = this.fromMoney(s.getResourceName());
        }
        this.printRow(path, s.getDescription(), from, Optional.empty());
    }

    private void printHeader(boolean withUrl) {
        this.console.appendLine(
                this.format.text("Path", PATH_WIDTH)
                + this.format.text("Description", DESC_WIDTH)
                + this.format.text("From", FROM_WIDTH)
                + (withUrl ? "URL" : ""));
    }

    private void printRow(String path, String description, Optional<YearMonth> from, Optional<String> url) {
        this.console.appendLine(
                this.format.text(path, PATH_WIDTH)
                + this.format.text(description, DESC_WIDTH)
                + this.format.text(from.map(YearMonth::toString).orElse("missing"), FROM_WIDTH)
                + url.orElse(""));
    }

    private Optional<YearMonth> fromMoney(String resource) {
        if (!resourceExists(resource)) {
            return Optional.empty();
        }
        return safeFrom(() -> SeriesReader.readSeries(resource).getFrom());
    }

    private Optional<YearMonth> fromIndex(IndexSeries series) {
        final var resource = series.getResourceName();
        if (!resourceExists(resource)) {
            return Optional.empty();
        }
        if (series == IndexSeries.SEEN_PRICES) {
            return fromSeenPrices(resource);
        }
        return safeFrom(() -> SeriesReader.readIndexSeries(resource).getFrom());
    }

    private static Optional<YearMonth> fromSeenPrices(String resource) {
        return safeFrom(() -> SeriesReader.read(resource, SEEN_PRICES_TR)
                .values()
                .stream()
                .flatMap(List::stream)
                .map(SeenPrice::dmy)
                .map(YearMonth::from)
                .min(YearMonth::compareTo)
                .orElseThrow());
    }

    private static boolean resourceExists(String resource) {
        return Files.exists(Path.of(SeriesReader.APP_RESOURCES + resource));
    }

    private static Optional<YearMonth> safeFrom(Supplier<YearMonth> supplier) {
        try {
            return Optional.of(supplier.get());
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }

    private static Map<String, QuoteSource.Config> loadSources() {
        try {
            return IndexSeriesUpdater.loadSources(Path.of(UpdateIndexSeries.DEFAULT_SOURCES));
        } catch (IOException ex) {
            return Map.of();
        }
    }
}
