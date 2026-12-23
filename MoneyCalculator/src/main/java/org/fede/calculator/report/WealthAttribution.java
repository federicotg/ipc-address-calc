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

import static java.math.BigDecimal.ZERO;
import java.text.MessageFormat;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.fede.calculator.chart.BarChart;
import org.fede.calculator.chart.ChartStyle;
import org.fede.calculator.chart.Scale;
import org.fede.calculator.chart.TimeSeriesChart;
import org.fede.calculator.chart.ValueFormat;
import org.fede.calculator.money.Accumulator;
import static org.fede.calculator.money.Currency.USD;
import org.fede.calculator.money.Inflation;
import static org.fede.calculator.money.MathConstants.C;
import org.fede.calculator.money.MoneyAmount;
import org.fede.calculator.money.SlidingWindow;
import org.fede.calculator.money.series.MoneyAmountSeries;
import org.fede.calculator.money.series.SortedMapMoneyAmountSeries;
import org.fede.calculator.money.series.YearMonthUtil;
import org.jfree.data.category.DefaultCategoryDataset;

/**
 * Splits real-USD net-worth change into net contributions vs market return:
 * {@code Δ savings = contributions + return}. Also shows net capital deployed
 * into investments as context (not part of the attribution equation).
 *
 * @author fede
 */
public class WealthAttribution {

    private static final MoneyAmount ZERO_USD = MoneyAmount.zero(USD);

    private final Console console;
    private final Format format;
    private final Series series;

    public WealthAttribution(Console console, Format format, Series series) {
        this.console = console;
        this.format = format;
        this.series = series;
    }

    public void report(Map<String, String> params) {
        new By().by(
                params,
                this::quarterReport,
                this::halfReport,
                this::yearlyReport,
                this::monthlyReport,
                this::yearlyReport);
    }

    public void chart() {
        final var attr = this.attribution();
        final var byYear = this.group(attr, ym -> String.valueOf(ym.getYear()));

        final var dataset = new DefaultCategoryDataset();
        byYear.keySet()
                .stream()
                .sorted()
                .forEach(year -> {
                    final var row = byYear.get(year);
                    dataset.addValue(row.contributions().amount(), "Contributions", year);
                    dataset.addValue(row.marketReturn().amount(), "Market Return", year);
                });

        new BarChart(new ChartStyle(ValueFormat.CURRENCY, Scale.LINEAR))
                .create("Wealth Attribution by Year", "Year", dataset, "wealth-attribution-year");

        final var cumulativeContributions = new Accumulator().sum(attr.contributions());
        cumulativeContributions.setName("Cumulative Contributions");
        final var cumulativeInvested = new Accumulator().sum(attr.invested());
        cumulativeInvested.setName("Cumulative Invested");
        final var cumulativeReturn = new Accumulator().sum(attr.marketReturn());
        cumulativeReturn.setName("Cumulative Market Return");
        final var cumulativeChange = new Accumulator().sum(attr.change());
        cumulativeChange.setName("Cumulative Wealth Change");

        new TimeSeriesChart()
                .create(
                        "Wealth Attribution Cumulative",
                        List.of(
                                cumulativeContributions,
                                cumulativeInvested,
                                cumulativeReturn,
                                cumulativeChange),
                        "wealth-attribution-cumulative");
    }

    private void yearlyReport() {
        this.groupedReport(
                "Wealth Attribution by Year",
                ym -> String.valueOf(ym.getYear()));
    }

    private void halfReport() {
        this.groupedReport(
                "Wealth Attribution by Half",
                YearMonthUtil::half);
    }

    private void quarterReport() {
        this.groupedReport(
                "Wealth Attribution by Quarter",
                YearMonthUtil::quarter);
    }

    private void monthlyReport() {
        this.groupedReport(
                "Wealth Attribution by Month",
                YearMonthUtil::monthString);
    }

    private void groupedReport(String title, Function<YearMonth, String> classifier) {
        final var attr = this.attribution();
        final var grouped = this.group(attr, classifier);

        this.console.appendLine(this.format.title(title));
        this.printHeader();
        this.printSeparator();

        grouped.keySet()
                .stream()
                .sorted()
                .forEach(period -> {
                    final var row = grouped.get(period);
                    this.printRow(
                            period,
                            row.change(),
                            row.contributions(),
                            row.invested(),
                            row.marketReturn());
                });

        this.printSeparator();
        this.printHeader();
        this.printTotals(attr);
    }

    private void printHeader() {
        this.console.appendLine(MessageFormat.format("{0}{1}{2}{3}{4}{5}{6}",
                this.format.text(" ", 8),
                this.format.center("Change", 14),
                this.format.center("Contrib", 14),
                this.format.center("Invested", 14),
                this.format.center("Return", 14),
                this.format.center("Ret/Δ", 10),
                this.format.center("Inv/C", 10)));
    }

    private void printSeparator() {
        this.console.appendLine(IntStream.range(0, 84)
                .mapToObj(i -> "-")
                .collect(Collectors.joining()));
    }

    private void printRow(
            String label,
            MoneyAmount change,
            MoneyAmount contrib,
            MoneyAmount invested,
            MoneyAmount market) {
        this.console.appendLine(MessageFormat.format("{0}{1}{2}{3}{4}{5}{6}",
                this.format.text(label, 8),
                this.format.currencyPL(change.amount(), 14),
                this.format.currencyPL(contrib.amount(), 14),
                this.format.currencyPL(invested.amount(), 14),
                this.format.currencyPL(market.amount(), 14),
                this.share(market, change),
                this.share(invested, contrib)));
    }

    private String share(MoneyAmount part, MoneyAmount whole) {
        if (whole.isZero()) {
            return this.format.percent(ZERO, 10);
        }
        return this.format.percent(part.amount().divide(whole.amount(), C), 10);
    }

    private void printTotals(Attribution attr) {
        final var totalChange = sum(attr.change());
        final var totalContrib = sum(attr.contributions());
        final var totalInvested = sum(attr.invested());
        final var totalReturn = sum(attr.marketReturn());
        this.printRow("Total", totalChange, totalContrib, totalInvested, totalReturn);

        final var savings = this.series.realSavings();
        final var start = savings.getAmountOrElseZero(attr.from().minusMonths(1));
        final var end = savings.getAmountOrElseZero(attr.to());

        this.console.appendLine("");
        this.console.appendLine(MessageFormat.format(
                " Start {0}  End {1}  Δ check {2}",
                this.format.currency(start, 14),
                this.format.currency(end, 14),
                this.format.currencyPL(end.subtract(start).amount(), 14)));

        if (!totalChange.isZero()) {
            this.console.appendLine(MessageFormat.format(
                    " Growth from contributions {0}  from market {1}",
                    this.format.percent(totalContrib.amount().divide(totalChange.amount(), C)),
                    this.format.percent(totalReturn.amount().divide(totalChange.amount(), C))));
        }
        if (!totalContrib.isZero()) {
            this.console.appendLine(MessageFormat.format(
                    " Of contributions, invested {0}",
                    this.format.percent(totalInvested.amount().divide(totalContrib.amount(), C))));
        }
    }

    private Map<String, PeriodRow> group(Attribution attr, Function<YearMonth, String> classifier) {
        final Map<String, PeriodRow> grouped = HashMap.newHashMap(32);
        for (var ym = attr.from(); !ym.isAfter(attr.to()); ym = ym.plusMonths(1)) {
            final var key = classifier.apply(ym);
            final var change = attr.change().getAmountOrElseZero(ym);
            final var contrib = attr.contributions().getAmountOrElseZero(ym);
            final var invested = attr.invested().getAmountOrElseZero(ym);
            final var market = attr.marketReturn().getAmountOrElseZero(ym);
            grouped.merge(
                    key,
                    new PeriodRow(change, contrib, invested, market),
                    PeriodRow::add);
        }
        return grouped;
    }

    private Attribution attribution() {
        final var savings = this.series.realSavings();
        final var contributions = this.series.realNetSavings();
        final var invested = this.series.realNetInvestedCashFlows();
        final var change = new SlidingWindow(1).change(savings);

        final var from = YearMonthUtil.max(change.getFrom(), contributions.getFrom());
        final var to = YearMonthUtil.min(
                Inflation.usdInflation().getTo(),
                YearMonthUtil.min(savings.getTo(), contributions.getTo()));

        final var alignedChange = new SortedMapMoneyAmountSeries(USD, "Wealth Change");
        final var alignedContrib = new SortedMapMoneyAmountSeries(USD, "Contributions");
        final var alignedInvested = new SortedMapMoneyAmountSeries(USD, "Invested");
        final var alignedReturn = new SortedMapMoneyAmountSeries(USD, "Market Return");

        for (var ym = from; !ym.isAfter(to); ym = ym.plusMonths(1)) {
            final var delta = change.getAmountOrElseZero(ym);
            final var contrib = contributions.getAmountOrElseZero(ym);
            alignedChange.putAmount(ym, delta);
            alignedContrib.putAmount(ym, contrib);
            alignedInvested.putAmount(ym, invested.getAmountOrElseZero(ym));
            alignedReturn.putAmount(ym, delta.subtract(contrib));
        }

        return new Attribution(from, to, alignedChange, alignedContrib, alignedInvested, alignedReturn);
    }

    private static MoneyAmount sum(MoneyAmountSeries series) {
        return series.moneyAmountStream().reduce(ZERO_USD, MoneyAmount::add);
    }

    private record Attribution(
            YearMonth from,
            YearMonth to,
            MoneyAmountSeries change,
            MoneyAmountSeries contributions,
            MoneyAmountSeries invested,
            MoneyAmountSeries marketReturn) {

    }

    private record PeriodRow(
            MoneyAmount change,
            MoneyAmount contributions,
            MoneyAmount invested,
            MoneyAmount marketReturn) {

        PeriodRow add(PeriodRow other) {
            return new PeriodRow(
                    this.change.add(other.change),
                    this.contributions.add(other.contributions),
                    this.invested.add(other.invested),
                    this.marketReturn.add(other.marketReturn));
        }
    }
}
