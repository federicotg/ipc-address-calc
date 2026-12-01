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
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.fede.calculator.money.series.SeriesReader;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code update-s2} console command. Fetches Swiss Medical S2
 * {@code valor_capital} for the current month from SSS and updates the matching
 * healthcare amounts in the flows file (stored as negatives).
 *
 * @author fede
 */
public class UpdateS2Prices {

    private static final String API
            = "https://cuadrostarifarios.sssalud.gob.ar/api/getCuadrosTarifarios"
            + "?page=1&per_page=20&periodo=%s&rnemp=113328&nombre_plan=S2"
            + "&region=BSAS+INTERIOR+-+SANTA+FE&modalidad_adhesion=1"
            + "&rango_etario_desde=%d&rango_etario_hasta=%d&rango_etario=%d+-+%d";

    private static final List<Plan> PLANS = List.of(
            new Plan("S2 56-60", 56, 60),
            new Plan("S2 61+", 61, 100));

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private final Console console;
    private final Supplier<HttpClient> clientSupplier;

    public UpdateS2Prices(Console console, Supplier<HttpClient> clientSupplier) {
        this.console = console;
        this.clientSupplier = clientSupplier;
    }

    /**
     * Supported params: {@code period=yyyyMM} (default: current month),
     * {@code dry-run=true}, {@code file=<flows.json>}, {@code repo=<path>}.
     */
    public void run(Map<String, String> params) {
        try {
            final var repo = Path.of(params.getOrDefault("repo", SeriesReader.APP_RESOURCES));
            final var fileName = params.getOrDefault(
                    "file",
                    SeriesReader.readEnvironment().getProperty("flows", "flows_S2.json"));
            final var target = repo.resolve(fileName);
            final var period = parsePeriod(params.get("period"));
            final var dryRun = Boolean.parseBoolean(params.getOrDefault("dry-run", "false"));

            if (!Files.exists(target)) {
                console.appendLine("error: missing target file: " + target);
                return;
            }

            final var client = this.clientSupplier.get();
            final var quotes = fetchQuotes(client, period);

            var text = Files.readString(target);
            var changed = false;
            for (var quote : quotes) {
                print(quote);
                final var amountText = "-" + quote.valorCapital().toPlainString();
                final var updated = replaceAmount(text, quote.plan().name(), amountText);
                if (updated.isEmpty()) {
                    console.appendLine("error: could not find amount for " + quote.plan().name());
                    console.appendLine("");
                    continue;
                }
                text = updated.get();
                changed = true;
                console.appendLine("");
            }

            if (!dryRun && changed) {
                Files.writeString(target, text);
                console.appendLine("wrote: " + target);
            } else if (dryRun) {
                console.appendLine("dry-run: no changes written");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            console.appendLine("error: interrupted");
        } catch (Exception e) {
            console.appendLine("error: " + describe(e));
        }
    }

    private List<Quote> fetchQuotes(HttpClient client, YearMonth period) throws Exception {
        final var periodo = "%d%02d".formatted(period.getYear(), period.getMonthValue());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            final var futures = PLANS.stream()
                    .map(plan -> executor.submit(() -> fetchQuote(client, plan, periodo)))
                    .toList();

            final var quotes = new ArrayList<Quote>(PLANS.size());
            for (int i = 0; i < futures.size(); i++) {
                try {
                    quotes.add(futures.get(i).get());
                } catch (ExecutionException e) {
                    throw e.getCause() instanceof Exception ex ? ex : e;
                }
            }
            return List.copyOf(quotes);
        }
    }

    private Quote fetchQuote(HttpClient client, Plan plan, String periodo)
            throws IOException, InterruptedException {
        final var url = API.formatted(
                periodo, plan.fromAge(), plan.toAge(), plan.fromAge(), plan.toAge());
        final var request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "application/json")
                .header("User-Agent", "mc-update-s2/1.0")
                .GET()
                .build();
        final var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) {
            throw new IOException("Could not read %s: HTTP %d".formatted(url, response.statusCode()));
        }
        final var payload = MAPPER.readTree(response.body());
        final var data = payload.path("data");
        if (!data.isArray() || data.isEmpty()) {
            throw new IOException("No tariff data for " + plan.name() + " period " + periodo);
        }
        final var valor = decimalFrom(data.path(0).path("valor_capital"))
                .orElseThrow(() -> new IOException("Missing valor_capital for " + plan.name()));
        return new Quote(plan, periodo, url, valor);
    }

    static Optional<String> replaceAmount(String text, String name, String amountText) {
        final var pattern = Pattern.compile(
                "(?<prefix>\"name\"\\s*:\\s*\"" + Pattern.quote(name)
                + "\"\\s*,\\s*\"amount\"\\s*:\\s*)(?<amount>-?\\d+(?:\\.\\d+)?)");
        final var matcher = pattern.matcher(text);
        if (!matcher.find()) {
            return Optional.empty();
        }
        return Optional.of(
                text.substring(0, matcher.start("amount"))
                + amountText
                + text.substring(matcher.end("amount")));
    }

    private static YearMonth parsePeriod(String raw) {
        if (raw == null || raw.isBlank()) {
            return YearMonth.now();
        }
        final var trimmed = raw.strip();
        if (trimmed.matches("\\d{6}")) {
            return YearMonth.of(
                    Integer.parseInt(trimmed.substring(0, 4)),
                    Integer.parseInt(trimmed.substring(4, 6)));
        }
        return YearMonth.parse(trimmed);
    }

    private static Optional<BigDecimal> decimalFrom(JsonNode node) {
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

    private void print(Quote quote) {
        console.appendLine("plan: " + quote.plan().name());
        console.appendLine("period: " + quote.periodo());
        console.appendLine("source: " + quote.url());
        console.appendLine("valor_capital: " + quote.valorCapital().toPlainString());
        console.appendLine("amount: -" + quote.valorCapital().toPlainString());
    }

    private static String describe(Throwable t) {
        Throwable current = t;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    private record Plan(String name, int fromAge, int toAge) {

    }

    private record Quote(Plan plan, String periodo, String url, BigDecimal valorCapital) {

    }
}
