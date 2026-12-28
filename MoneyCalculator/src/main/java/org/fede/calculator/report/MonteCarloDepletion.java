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

import java.math.BigDecimal;
import java.text.MessageFormat;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.fede.calculator.chart.ChartSeriesMapper;
import org.fede.calculator.chart.ChartStyle;
import org.fede.calculator.chart.Scale;
import org.fede.calculator.chart.TimeSeriesChart;
import org.fede.calculator.chart.ValueFormat;
import static org.fede.calculator.money.Currency.USD;
import static org.fede.calculator.money.MathConstants.C;
import org.fede.calculator.money.MoneyAmount;
import org.fede.calculator.money.series.SeriesReader;
import org.fede.calculator.money.series.SortedMapMoneyAmountSeries;

/**
 * Monte Carlo depletion: N correlated lognormal return paths through
 * {@link DepletionSimulator}, charting bad-tail portfolio percentiles (p5 / p10
 * / p20).
 *
 * <p>Properties: {@code mc.paths}, {@code mc.endYear}, optional {@code mc.seed},
 * plus vol/corr keys documented on {@link CorrelatedLognormalReturns}. CLI params
 * may override {@code paths}, {@code seed}, and {@code flows}.
 */
public class MonteCarloDepletion {

    private static final double[] PERCENTILES = {0.05d, 0.10d, 0.20d};
    private static final String[] PERCENTILE_NAMES = {"p5", "p10", "p20"};

    private final Format format;
    private final Series series;
    private final Console console;

    public MonteCarloDepletion(Format format, Series series, Console console) {
        this.format = format;
        this.series = series;
        this.console = console;
    }

    public void report(Map<String, String> params) {
        final var started = System.nanoTime();
        final var result = this.run(params);
        this.printReport(
                result.scenario(),
                result.volCorr(),
                result.paths(),
                result.seed(),
                result.survivors(),
                result.percentiles());
        this.paramLine("Elapsed", formatElapsed(System.nanoTime() - started));
    }

    public void chart(Map<String, String> params) {
        final var percentiles = this.run(params).percentiles();
        final var endExclusive = percentiles[0].getTo().plusMonths(1);
        new TimeSeriesChart(new ChartStyle(ValueFormat.CURRENCY, Scale.LINEAR))
                .createFromTimeSeries(
                        "Depletion Monte Carlo",
                        List.of(
                                ChartSeriesMapper.asTimeSeries(percentiles[0], endExclusive),
                                ChartSeriesMapper.asTimeSeries(percentiles[1], endExclusive),
                                ChartSeriesMapper.asTimeSeries(percentiles[2], endExclusive)),
                        USD,
                        "depletion-monte-carlo");
    }

    private RunResult run(Map<String, String> params) {
        final var paths = Integer.parseInt(params.getOrDefault(
                "paths",
                String.valueOf(SeriesReader.readInt("mc.paths"))));
        final var endYear = SeriesReader.readInt("mc.endYear");
        final var seed = Optional.ofNullable(params.get("seed"))
                .or(() -> Optional.ofNullable(SeriesReader.readEnvironment().getProperty("mc.seed")))
                .filter(s -> !s.isBlank())
                .map(Long::parseLong)
                .orElse(null);

        final var scenario = DepletionSimulator.scenario(this.series, endYear, params.get("flows"));
        final var plan = DepletionSimulator.yearPlan(scenario);
        final var yearCount = plan.yearCount();
        final var startYear = plan.startYear();
        final var byYear = new double[yearCount][paths];

        final var generator = new CorrelatedLognormalReturns(scenario.expectedReturns(), seed);
        final var survivors = new AtomicInteger();

        IntStream.range(0, paths).parallel().forEach(p -> {
            final var pathSeed = seed == null
                    ? ThreadLocalRandom.current().nextLong()
                    : seed + p;
            final var returns = generator.withSeed(pathSeed).path(yearCount);
            final var pathTotals = new double[yearCount];
            if (DepletionSimulator.simulateTotals(scenario, plan, returns, pathTotals)) {
                survivors.incrementAndGet();
            }
            for (var y = 0; y < yearCount; y++) {
                byYear[y][p] = pathTotals[y];
            }
        });

        return new RunResult(
                scenario,
                generator.params(),
                paths,
                seed,
                survivors.get(),
                this.percentileSeries(byYear, startYear));
    }

    private record RunResult(
            DepletionSimulator.Scenario scenario,
            CorrelatedLognormalReturns.VolCorr volCorr,
            int paths,
            Long seed,
            int survivors,
            SortedMapMoneyAmountSeries[] percentiles) {
    }

    private static String formatElapsed(long nanos) {
        final var seconds = nanos / 1_000_000_000.0d;
        if (seconds < 1.0d) {
            return MessageFormat.format("{0} ms", Math.round(nanos / 1_000_000.0d));
        }
        return MessageFormat.format("{0,number,#.###} s", seconds);
    }

    private SortedMapMoneyAmountSeries[] percentileSeries(double[][] byYear, int startYear) {
        final var out = new SortedMapMoneyAmountSeries[PERCENTILES.length];
        for (var i = 0; i < PERCENTILES.length; i++) {
            out[i] = new SortedMapMoneyAmountSeries(USD, PERCENTILE_NAMES[i]);
        }

        for (var y = 0; y < byYear.length; y++) {
            final var values = byYear[y].clone();
            Arrays.sort(values);
            final var ym = YearMonth.of(startYear + y, 12);
            for (var i = 0; i < PERCENTILES.length; i++) {
                out[i].putAmount(ym, new MoneyAmount(percentile(values, PERCENTILES[i]), USD));
            }
        }
        return out;
    }

    private static BigDecimal percentile(double[] sortedAscending, double p) {
        final var n = sortedAscending.length;
        if (n == 0) {
            return BigDecimal.ZERO;
        }
        final var idx = (int) Math.floor(p * (n - 1));
        return BigDecimal.valueOf(sortedAscending[idx]);
    }

    private void printReport(
            DepletionSimulator.Scenario scenario,
            CorrelatedLognormalReturns.VolCorr volCorr,
            int paths,
            Long seed,
            int survivors,
            SortedMapMoneyAmountSeries[] percentiles) {

        this.console.appendLine(this.format.title("Depletion Monte Carlo"));
        this.console.appendLine(this.format.subtitle(
                "Until " + scenario.endYear() + " · bad-tail percentiles · lognormal geom. mean"));

        this.paramLine("Paths", this.format.number(BigDecimal.valueOf(paths), 12));
        this.paramLine("Seed", seed == null ? "random" : String.valueOf(seed));
        this.paramLine(
                "Survival @ end",
                this.format.percent(
                        BigDecimal.valueOf(survivors).divide(BigDecimal.valueOf(paths), C),
                        12));
        this.paramLine("Initial portfolio", this.format.currency(scenario.start().total(), 22));
        this.paramLine("Annual withdrawal", this.format.currency(scenario.annualWithdrawal(), 22));

        final var expected = scenario.expectedReturns();
        this.console.appendLine(this.format.subtitle("Expected geometric returns"));
        this.paramLine("US equity", this.format.percent(expected.us(), 12));
        this.paramLine("Dev. ex-US", this.format.percent(expected.exUs(), 12));
        this.paramLine("Emerging", this.format.percent(expected.em(), 12));
        this.paramLine("Bonds", this.format.percent(expected.bonds(), 12));
        this.paramLine("Cash", this.format.percent(expected.cash(), 12));

        this.console.appendLine(this.format.subtitle("Vol (σ)"));
        this.paramLine("US / ex-US / EM", MessageFormat.format(
                "{0} / {1} / {2}",
                this.format.percent(BigDecimal.valueOf(volCorr.volUs()), 8),
                this.format.percent(BigDecimal.valueOf(volCorr.volExUs()), 8),
                this.format.percent(BigDecimal.valueOf(volCorr.volEm()), 8)));
        this.paramLine("Bonds / cash", MessageFormat.format(
                "{0} / {1}",
                this.format.percent(BigDecimal.valueOf(volCorr.volBonds()), 8),
                this.format.percent(BigDecimal.valueOf(volCorr.volCash()), 8)));

        this.console.appendLine(this.format.subtitle("Correlations"));
        this.paramLine("US-exUS / US-EM / exUS-EM", MessageFormat.format(
                "{0} / {1} / {2}",
                this.format.number(BigDecimal.valueOf(volCorr.corrUsExUs()), 8),
                this.format.number(BigDecimal.valueOf(volCorr.corrUsEm()), 8),
                this.format.number(BigDecimal.valueOf(volCorr.corrExUsEm()), 8)));
        this.paramLine("US-bonds / exUS-bonds / EM-bonds", MessageFormat.format(
                "{0} / {1} / {2}",
                this.format.number(BigDecimal.valueOf(volCorr.corrUsBonds()), 8),
                this.format.number(BigDecimal.valueOf(volCorr.corrExUsBonds()), 8),
                this.format.number(BigDecimal.valueOf(volCorr.corrEmBonds()), 8)));

        this.console.appendLine(this.format.subtitle("Bad-tail portfolio (selected years)"));
        this.console.appendLine(
                this.format.text("Year", 6),
                this.format.text("p5", 12),
                this.format.text("p10", 12),
                this.format.text("p20", 12));

        final var startYear = scenario.now().getYear();
        final var endYear = scenario.endYear();
        for (var year = startYear; year <= endYear; year++) {
            if (year != startYear && year != endYear && (year - startYear) % 2 != 0) {
                continue;
            }
            final var ym = YearMonth.of(year, 12);
            this.console.appendLine(
                    this.format.text(String.valueOf(year), 6),
                    this.format.text(this.format.currencyShort(percentiles[0].getAmountOrElseZero(ym).amount()), 12),
                    this.format.text(this.format.currencyShort(percentiles[1].getAmountOrElseZero(ym).amount()), 12),
                    this.format.text(this.format.currencyShort(percentiles[2].getAmountOrElseZero(ym).amount()), 12));
        }
    }

    private void paramLine(String label, String value) {
        this.console.appendLine(this.format.text(label, 32), value);
    }
}
