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
import static java.math.BigDecimal.ONE;
import java.text.MessageFormat;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import static org.fede.calculator.money.Currency.USD;
import static org.fede.calculator.money.MathConstants.C;
import static java.time.temporal.ChronoUnit.MONTHS;
import org.fede.calculator.money.MoneyAmount;
import org.fede.calculator.money.series.SeriesReader;

/**
 * Year-by-year depletion path: real portfolio (no PV of future flows), constant
 * real withdrawal from {@code finiteHorizonRate} on the starting total, cash
 * flows credited as cash when they occur, excess cash deployed into target
 * weights the following year, and withdrawals taken from excess cash first.
 */
public class DepletionPath {

    private static final MoneyAmount ZERO = MoneyAmount.zero(USD);

    private final Format format;
    private final Series series;
    private final Console console;
    private final LastAmounts last = new LastAmounts();

    public DepletionPath(Format format, Series series, Console console) {
        this.format = format;
        this.series = series;
        this.console = console;
    }

    public void report() {
        final var now = YearMonth.now();
        final var equity = this.last.last();
        final var cash = this.series.realSavings(AssetClass.CASH).getAmount(now);
        final var bonds = this.series.realSavings(AssetClass.BONDS).getAmountOrElseZero(now);
        final var calc = new CAEYSafeWithdrawalRate()
                .detail(equity.us(), equity.exUs(), equity.em(), bonds, cash);

        final var usWeight = SeriesReader.readPercent("target.usEquity");
        final var exUsWeight = SeriesReader.readPercent("target.devExUs");
        final var emWeight = SeriesReader.readPercent("target.emerging");
        final var bondsWeight = SeriesReader.readPercent("target.bonds");
        final var investedWeight = usWeight.add(exUsWeight, C).add(emWeight, C).add(bondsWeight, C);

        final var usReturn = calc.a().add(calc.b().multiply(ONE.divide(calc.cape(), C), C), C);
        final var exUsReturn = calc.a().add(calc.b().multiply(ONE.divide(calc.capeExUs(), C), C), C);
        final var emReturn = calc.a().add(calc.b().multiply(ONE.divide(calc.capeEmerging(), C), C), C);
        final var bondsReturn = calc.bondsRealYield();
        final var cashReturn = calc.cashRealYield();

        final var essentialMonthly = new Future(this.series)
                .retirementSpending()
                .get(ExpenseTier.ESSENTIAL)
                .getAmount(now.plusMonths(-1));
        final var cashMonths = SeriesReader.readBigDecimal("target.cash.months");

        var portfolio = new Portfolio(equity.us(), equity.exUs(), equity.em(), bonds, cash);
        final var initialTotal = portfolio.total();
        final var annualWithdrawal = initialTotal.adjust(ONE, calc.finiteHorizonRate());

        final var flows = Future.usdFlows();
        final var rows = new ArrayList<YearRow>(calc.endYear() - now.getYear() + 1);

        for (var year = now.getYear(); year <= calc.endYear(); year++) {
            final var isFirst = year == now.getYear();

            if (!isFirst) {
                portfolio = this.deployExcessCash(
                        portfolio, usWeight, exUsWeight, emWeight, bondsWeight, investedWeight,
                        essentialMonthly, cashMonths);
                portfolio = this.applyReturns(
                        portfolio, usReturn, exUsReturn, emReturn, bondsReturn, cashReturn);
            }

            final var monthsInYear = this.withdrawalMonths(year, now, calc.endYear());
            final var yearFlows = this.flowsInYear(flows, year, now, calc.endYear());
            if (yearFlows.amount().signum() >= 0) {
                portfolio = portfolio.withCash(portfolio.cash().add(yearFlows));
            } else {
                // Outflows are spent from the portfolio (excess cash first, then invested).
                portfolio = this.withdraw(
                        portfolio,
                        new MoneyAmount(yearFlows.amount().negate(), USD),
                        essentialMonthly,
                        cashMonths);
            }

            if (monthsInYear <= 0) {
                rows.add(new YearRow(year, yearFlows, ZERO, portfolio.total(), portfolio));
                continue;
            }

            final var planned = annualWithdrawal.adjust(
                    BigDecimal.valueOf(12L),
                    BigDecimal.valueOf(monthsInYear));
            final var withdrawn = planned.min(portfolio.total());
            portfolio = this.withdraw(portfolio, withdrawn, essentialMonthly, cashMonths);

            rows.add(new YearRow(year, yearFlows, withdrawn, portfolio.total(), portfolio));

            if (portfolio.total().isZero() || withdrawn.amount().compareTo(planned.amount()) < 0) {
                break;
            }
        }

        this.printReport(
                calc,
                initialTotal,
                annualWithdrawal,
                usReturn,
                exUsReturn,
                emReturn,
                bondsReturn,
                cashReturn,
                usWeight,
                exUsWeight,
                emWeight,
                bondsWeight,
                cashMonths,
                rows);
    }

    private void printReport(
            CAEYSafeWithdrawalRate.WithdrawalDetail calc,
            MoneyAmount initialTotal,
            MoneyAmount annualWithdrawal,
            BigDecimal usReturn,
            BigDecimal exUsReturn,
            BigDecimal emReturn,
            BigDecimal bondsReturn,
            BigDecimal cashReturn,
            BigDecimal usWeight,
            BigDecimal exUsWeight,
            BigDecimal emWeight,
            BigDecimal bondsWeight,
            BigDecimal cashMonths,
            List<YearRow> rows) {

        this.console.appendLine(this.format.title("Depletion Path"));
        this.console.appendLine(this.format.subtitle(MessageFormat.format(
                "Until {0} · real portfolio · no double-counted flows",
                calc.endYear())));

        this.paramLine("Initial portfolio", this.format.currency(initialTotal, 22));
        this.paramLine("Finite-horizon rate", this.format.percent(calc.finiteHorizonRate(), 12));
        this.paramLine("Annual withdrawal", this.format.currency(annualWithdrawal, 22));
        this.paramLine("Cash buffer", this.format.number(cashMonths, 12) + " essential months");

        this.console.appendLine(this.format.subtitle("Expected real returns"));
        this.paramLine("US equity", this.format.percent(usReturn, 12));
        this.paramLine("Dev. ex-US", this.format.percent(exUsReturn, 12));
        this.paramLine("Emerging", this.format.percent(emReturn, 12));
        this.paramLine("Bonds", this.format.percent(bondsReturn, 12));
        this.paramLine("Cash", this.format.percent(cashReturn, 12));

        this.console.appendLine(this.format.subtitle("Target mix (invested)"));
        this.paramLine("US equity", this.format.percent(usWeight, 12));
        this.paramLine("Dev. ex-US", this.format.percent(exUsWeight, 12));
        this.paramLine("Emerging", this.format.percent(emWeight, 12));
        this.paramLine("Bonds", this.format.percent(bondsWeight, 12));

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
        this.console.appendLine("Flows: net cashflows of the year from the flows file. Inflows credit cash; outflows are spent from the portfolio.");
        this.console.appendLine("Withdraw: planned spend from the finite-horizon rate × initial total (prorated). Separate from flow outflows.");
        this.console.appendLine("Portfolio: total value at year end, after flows and withdrawal.");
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

    private Portfolio deployExcessCash(
            Portfolio p,
            BigDecimal usWeight,
            BigDecimal exUsWeight,
            BigDecimal emWeight,
            BigDecimal bondsWeight,
            BigDecimal investedWeight,
            MoneyAmount essentialMonthly,
            BigDecimal cashMonths) {

        final var targetCash = this.cashTarget(p.total(), essentialMonthly, cashMonths);
        if (p.cash().amount().compareTo(targetCash.amount()) <= 0 || investedWeight.signum() == 0) {
            return p;
        }

        final var excess = p.cash().subtract(targetCash);
        final var usAdd = excess.adjust(investedWeight, usWeight);
        final var exUsAdd = excess.adjust(investedWeight, exUsWeight);
        final var bondsAdd = excess.adjust(investedWeight, bondsWeight);
        final var emAdd = excess.subtract(usAdd).subtract(exUsAdd).subtract(bondsAdd);

        return new Portfolio(
                p.us().add(usAdd),
                p.exUs().add(exUsAdd),
                p.em().add(emAdd),
                p.bonds().add(bondsAdd),
                targetCash);
    }

    private Portfolio applyReturns(
            Portfolio p,
            BigDecimal usReturn,
            BigDecimal exUsReturn,
            BigDecimal emReturn,
            BigDecimal bondsReturn,
            BigDecimal cashReturn) {
        return new Portfolio(
                p.us().adjust(ONE, ONE.add(usReturn, C)),
                p.exUs().adjust(ONE, ONE.add(exUsReturn, C)),
                p.em().adjust(ONE, ONE.add(emReturn, C)),
                p.bonds().adjust(ONE, ONE.add(bondsReturn, C)),
                p.cash().adjust(ONE, ONE.add(cashReturn, C)));
    }

    private Portfolio withdraw(
            Portfolio p,
            MoneyAmount amount,
            MoneyAmount essentialMonthly,
            BigDecimal cashMonths) {

        if (amount.isZero() || p.total().isZero()) {
            return p;
        }

        var need = amount.min(p.total());
        final var afterTotal = p.total().subtract(need);
        final var desiredCash = this.cashTarget(afterTotal, essentialMonthly, cashMonths);

        final var maxFromCash = p.cash().subtract(desiredCash).max(ZERO);
        final var fromCash = need.min(maxFromCash);
        var cash = p.cash().subtract(fromCash);
        need = need.subtract(fromCash);

        if (need.isZero()) {
            return new Portfolio(p.us(), p.exUs(), p.em(), p.bonds(), cash);
        }

        final var invested = p.us().add(p.exUs()).add(p.em()).add(p.bonds());
        if (invested.isZero()) {
            return new Portfolio(ZERO, ZERO, ZERO, ZERO, cash.subtract(need).max(ZERO));
        }

        final var sell = need.min(invested);
        final var usSell = p.us().adjust(invested.amount(), sell.amount());
        final var exUsSell = p.exUs().adjust(invested.amount(), sell.amount());
        final var bondsSell = p.bonds().adjust(invested.amount(), sell.amount());
        final var emSell = sell.subtract(usSell).subtract(exUsSell).subtract(bondsSell);

        cash = cash.subtract(need.subtract(sell)).max(ZERO);

        return new Portfolio(
                p.us().subtract(usSell).max(ZERO),
                p.exUs().subtract(exUsSell).max(ZERO),
                p.em().subtract(emSell).max(ZERO),
                p.bonds().subtract(bondsSell).max(ZERO),
                cash);
    }

    private MoneyAmount cashTarget(
            MoneyAmount total,
            MoneyAmount essentialMonthly,
            BigDecimal cashMonths) {
        if (total.isZero()) {
            return ZERO;
        }
        return essentialMonthly.adjust(ONE, cashMonths).min(total);
    }

    private MoneyAmount flowsInYear(List<Future.CashFlow> flows, int year, YearMonth now, int endYear) {
        final var lastMonth = year == endYear ? 6 : 12;
        var sum = ZERO;
        for (var month = 1; month <= lastMonth; month++) {
            final var ym = YearMonth.of(year, month);
            if (!ym.isAfter(now)) {
                continue;
            }
            sum = sum.add(this.flowAt(flows, ym));
        }
        return sum;
    }

    private MoneyAmount flowAt(List<Future.CashFlow> flows, YearMonth ym) {
        return flows.stream()
                .filter(cf -> !ym.isBefore(cf.start()) && !ym.isAfter(cf.end()))
                .map(cf -> new MoneyAmount(cf.amount(), USD))
                .reduce(ZERO, MoneyAmount::add);
    }

    /**
     * Withdrawal months in {@code year}: from the month after {@code now}
     * through December, or through June of {@code endYear}.
     */
    private int withdrawalMonths(int year, YearMonth now, int endYear) {
        final var start = now.plusMonths(1);
        final var yearStart = YearMonth.of(year, 1);
        final var yearEnd = year == endYear
                ? YearMonth.of(endYear, 6)
                : YearMonth.of(year, 12);

        final var from = start.isAfter(yearStart) ? start : yearStart;
        if (from.isAfter(yearEnd)) {
            return 0;
        }
        return (int) (MONTHS.between(from, yearEnd) + 1);
    }

    private record Portfolio(
            MoneyAmount us,
            MoneyAmount exUs,
            MoneyAmount em,
            MoneyAmount bonds,
            MoneyAmount cash) {

        private MoneyAmount total() {
            return this.us.add(this.exUs).add(this.em).add(this.bonds).add(this.cash);
        }

        private Portfolio withCash(MoneyAmount newCash) {
            return new Portfolio(this.us, this.exUs, this.em, this.bonds, newCash);
        }
    }

    private record YearRow(
            int year,
            MoneyAmount flows,
            MoneyAmount withdrawn,
            MoneyAmount endTotal,
            Portfolio parts) {

    }
}
