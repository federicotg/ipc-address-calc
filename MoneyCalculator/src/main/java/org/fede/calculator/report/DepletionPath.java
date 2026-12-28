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
import java.util.Collections;
import java.util.List;
import java.util.Map;
import static org.fede.calculator.money.MathConstants.C;
import org.fede.calculator.money.MoneyAmount;
import org.fede.calculator.money.series.SeriesReader;

/**
 * Expected-path depletion report: constant real returns equal to the CAPE
 * geometric expected return each year. See {@link DepletionSimulator}.
 */
public class DepletionPath {

    private final Format format;
    private final Series series;
    private final Console console;

    public DepletionPath(Format format, Series series, Console console) {
        this.format = format;
        this.series = series;
        this.console = console;
    }

    public void report(Map<String, String> params) {
        final var scenario = DepletionSimulator.scenario(
                this.series, SeriesReader.readInt("swr.endYear"), params.get("flows"));
        final var plan = DepletionSimulator.yearPlan(scenario);
        final var returns = Collections.nCopies(plan.yearCount(), scenario.expectedReturns());
        final var rows = DepletionSimulator.simulate(scenario, plan, returns);

        this.printReport(scenario, rows);
    }

    private void printReport(
            DepletionSimulator.Scenario scenario,
            List<DepletionSimulator.YearRow> rows) {

        final var calc = scenario.calc();
        final var expected = scenario.expectedReturns();

        this.console.appendLine(this.format.title("Depletion Path"));
        this.console.appendLine(this.format.subtitle(
                "Until " + scenario.endYear() + " · real portfolio · no double-counted flows"));

        this.paramLine("Initial portfolio", this.format.currency(scenario.start().total(), 22));
        this.paramLine("Finite-horizon rate", this.format.percent(calc.finiteHorizonRate(), 12));
        this.paramLine("Annual withdrawal", this.format.currency(scenario.annualWithdrawal(), 22));
        this.paramLine(
                "Capital gains tax",
                this.format.percent(scenario.capitalGainsTaxRate(), 12)
                        + " of prior-year invested sales");
        this.paramLine(
                "Cash buffer",
                this.format.number(SeriesReader.readBigDecimal("target.cash.months"), 12)
                        + " essential months");

        this.console.appendLine(this.format.subtitle("Expected real returns"));
        this.paramLine("US equity", this.format.percent(expected.us(), 12));
        this.paramLine("Dev. ex-US", this.format.percent(expected.exUs(), 12));
        this.paramLine("Emerging", this.format.percent(expected.em(), 12));
        this.paramLine("Bonds", this.format.percent(expected.bonds(), 12));
        this.paramLine("Cash", this.format.percent(expected.cash(), 12));

        this.console.appendLine(this.format.subtitle("Target mix (invested)"));
        this.paramLine("US equity", this.format.percent(scenario.usWeight(), 12));
        this.paramLine("Dev. ex-US", this.format.percent(scenario.exUsWeight(), 12));
        this.paramLine("Emerging", this.format.percent(scenario.emWeight(), 12));
        this.paramLine("Bonds", this.format.percent(scenario.bondsWeight(), 12));

        this.console.appendLine(this.format.subtitle("Year by year"));
        this.console.appendLine(
                this.format.text("Year", 6),
                this.format.text("Flows", 10),
                this.format.text("Withdraw", 10),
                this.format.text("Portfolio", 10),
                this.format.text("Cash", 8),
                this.format.text("US", 8),
                this.format.text("ExUS", 8),
                this.format.text("EM", 8),
                this.format.text("Bonds", 8));

        for (var row : rows) {
            final var total = row.endTotal();
            final var parts = row.parts();
            this.console.appendLine(
                    this.format.text(String.valueOf(row.year()), 6),
                    this.format.text(this.format.currencyShort(row.flows().amount()), 10),
                    this.format.text(this.format.currencyShort(row.withdrawn().amount()), 10),
                    this.format.text(this.format.currencyShort(total.amount()), 10),
                    this.weightCell(parts.cash(), total),
                    this.weightCell(parts.us(), total),
                    this.weightCell(parts.exUs(), total),
                    this.weightCell(parts.em(), total),
                    this.weightCell(parts.bonds(), total));
        }

        if (!rows.isEmpty()) {
            final var last = rows.getLast();
            this.console.appendLine("");
            this.paramLine(
                    "Ends",
                    MessageFormat.format(
                            "{0} with {1}",
                            last.year(),
                            this.format.currency(last.endTotal(), 16)));
        }

        this.console.appendLine("");
        this.console.appendLine(this.format.subtitle("Columns"));
        this.console.appendLine("Flows: net cashflows of the year from the flows file, minus capital-gains tax due this year (rate × invested assets sold last year; cash draws excluded).");
        this.console.appendLine("Withdraw: portfolio draw after netting flows against planned spend (finite-horizon rate × initial total, prorated). Zero when flows cover the year; surplus stays as cash.");
        this.console.appendLine("Portfolio: total value at year end, after net funding.");
        this.console.appendLine("Cash / US / ExUS / EM / Bonds: portfolio weights at year end.");
    }

    private String weightCell(MoneyAmount amount, MoneyAmount total) {
        if (total.isZero()) {
            return this.format.text(this.format.percent(BigDecimal.ZERO), 8);
        }
        return this.format.text(
                this.format.percent(amount.amount().divide(total.amount(), C)),
                8);
    }

    private void paramLine(String label, String value) {
        this.console.appendLine(this.format.text(label, 28), value);
    }
}
