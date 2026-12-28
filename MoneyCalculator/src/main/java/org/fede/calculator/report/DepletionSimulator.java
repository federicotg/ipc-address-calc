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
import static java.time.temporal.ChronoUnit.MONTHS;
import java.util.ArrayList;
import java.util.List;
import static org.fede.calculator.money.Currency.USD;
import static org.fede.calculator.money.MathConstants.C;
import org.fede.calculator.money.MoneyAmount;
import org.fede.calculator.money.series.SeriesReader;

/**
 * Year-by-year depletion engine: real portfolio (no PV of future flows), fixed
 * real withdrawal netted against that year's cash flows, excess cash deployed
 * into target weights the following year, withdrawals from excess cash first.
 * Returns for each year are supplied by the caller (constant path or Monte
 * Carlo draws).
 *
 * <p>Each year the portfolio funds
 * {@code max(0, plannedSpend - netFlows + cgt)}. Net flows come from the flows
 * file; capital-gains tax is {@code capitalGainsTaxEffectiveRate} of invested
 * assets sold the previous year (cash draws do not count). When net flows cover
 * the year, nothing is sold and the surplus stays as cash. Path-independent
 * quantities (flows, withdrawal months, planned spend) live in
 * {@link YearPlan} and are computed once per scenario.
 */
public final class DepletionSimulator {

    private static final MoneyAmount ZERO = MoneyAmount.zero(USD);

    private DepletionSimulator() {
    }

    public static Scenario scenario(Series series, int endYear) {
        return scenario(series, endYear, null);
    }

    public static Scenario scenario(Series series, int endYear, String flowsFile) {
        final var now = YearMonth.now();
        final var last = new LastAmounts();
        final var equity = last.last();
        final var cash = series.realSavings(AssetClass.CASH).getAmount(now);
        final var bonds = series.realSavings(AssetClass.BONDS).getAmountOrElseZero(now);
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
        final var expected = new YearReturns(
                usReturn,
                exUsReturn,
                emReturn,
                calc.bondsRealYield(),
                calc.cashRealYield());

        final var essentialMonthly = new Future(series)
                .retirementSpending()
                .get(ExpenseTier.ESSENTIAL)
                .getAmount(now.plusMonths(-1));
        final var cashMonths = SeriesReader.readBigDecimal("target.cash.months");
        final var cashBuffer = essentialMonthly.adjust(ONE, cashMonths);

        final var start = new Portfolio(equity.us(), equity.exUs(), equity.em(), bonds, cash);
        final var annualWithdrawal = start.total().adjust(ONE, calc.finiteHorizonRate());
        final var capitalGainsTaxRate = SeriesReader.readPercent("capitalGainsTaxEffectiveRate");

        return new Scenario(
                now,
                endYear,
                start,
                annualWithdrawal,
                expected,
                usWeight,
                exUsWeight,
                emWeight,
                bondsWeight,
                investedWeight,
                cashBuffer,
                Future.usdFlows(flowsFile),
                capitalGainsTaxRate,
                calc);
    }

    /**
     * Precomputes per-year flows, withdrawal months and planned withdrawals.
     * Shared across every Monte Carlo path for the same scenario.
     */
    public static YearPlan yearPlan(Scenario scenario) {
        final var now = scenario.now();
        final var startYear = now.getYear();
        final var endYear = scenario.endYear();
        final var yearCount = endYear - startYear + 1;
        final var months = new int[yearCount];
        final var flows = new MoneyAmount[yearCount];
        final var planned = new MoneyAmount[yearCount];

        for (var i = 0; i < yearCount; i++) {
            final var year = startYear + i;
            months[i] = withdrawalMonths(year, now, endYear);
            flows[i] = flowsInYear(scenario.flows(), year, now, endYear);
            planned[i] = months[i] <= 0
                    ? ZERO
                    : scenario.annualWithdrawal().adjust(
                            BigDecimal.valueOf(12L),
                            BigDecimal.valueOf(months[i]));
        }
        return new YearPlan(startYear, months, flows, planned);
    }

    /**
     * Full year-by-year rows for reporting (e.g. {@code deplete}).
     */
    public static List<YearRow> simulate(
            Scenario scenario, YearPlan plan, List<YearReturns> returns) {
        validateReturns(scenario, plan, returns);

        var portfolio = scenario.start();
        var prevInvestedSold = ZERO;
        final var rows = new ArrayList<YearRow>(returns.size());

        for (var i = 0; i < plan.yearCount(); i++) {
            final var year = plan.startYear() + i;
            if (i > 0) {
                portfolio = deployExcessCash(portfolio, scenario);
                portfolio = applyReturns(portfolio, returns.get(i));
            }

            final var step = fundYear(
                    portfolio,
                    plan.flows()[i],
                    plan.planned()[i],
                    prevInvestedSold,
                    scenario);
            portfolio = step.portfolio();
            prevInvestedSold = step.investedSold();
            rows.add(new YearRow(
                    year, step.flows(), step.withdrawn(), portfolio.total(), portfolio));

            if (step.ruined()) {
                break;
            }
        }
        return rows;
    }

    /**
     * Monte Carlo fast path: writes end-of-year totals into {@code outTotals}
     * (zeros after ruin). Returns whether the path still has a positive
     * portfolio in the final year.
     */
    public static boolean simulateTotals(
            Scenario scenario,
            YearPlan plan,
            List<YearReturns> returns,
            double[] outTotals) {
        validateReturns(scenario, plan, returns);
        if (outTotals.length != plan.yearCount()) {
            throw new IllegalArgumentException(MessageFormat.format(
                    "outTotals length {0} != year count {1}",
                    outTotals.length,
                    plan.yearCount()));
        }

        for (var i = 0; i < outTotals.length; i++) {
            outTotals[i] = 0.0d;
        }

        var portfolio = scenario.start();
        var prevInvestedSold = ZERO;
        for (var i = 0; i < plan.yearCount(); i++) {
            if (i > 0) {
                portfolio = deployExcessCash(portfolio, scenario);
                portfolio = applyReturns(portfolio, returns.get(i));
            }

            final var step = fundYear(
                    portfolio,
                    plan.flows()[i],
                    plan.planned()[i],
                    prevInvestedSold,
                    scenario);
            portfolio = step.portfolio();
            prevInvestedSold = step.investedSold();
            outTotals[i] = portfolio.total().amount().doubleValue();

            if (step.ruined()) {
                return false;
            }
        }
        return outTotals[outTotals.length - 1] > 0.0d;
    }

    /**
     * Nets file flows and lagged capital-gains tax against planned spend, then
     * withdraws the residual (or keeps the surplus as cash).
     */
    private static YearStep fundYear(
            Portfolio portfolio,
            MoneyAmount fileFlows,
            MoneyAmount planned,
            MoneyAmount prevInvestedSold,
            Scenario scenario) {

        final var cgt = capitalGainsTax(prevInvestedSold, scenario.capitalGainsTaxRate());
        final var yearFlows = fileFlows.subtract(cgt);
        final var residual = planned.subtract(yearFlows);

        if (residual.amount().signum() > 0) {
            final var withdrawn = residual.min(portfolio.total());
            final var result = withdraw(portfolio, withdrawn, scenario.cashBuffer());
            final var ruined = result.portfolio().total().isZero()
                    || withdrawn.amount().compareTo(residual.amount()) < 0;
            return new YearStep(
                    result.portfolio(),
                    yearFlows,
                    withdrawn,
                    result.investedSold(),
                    ruined);
        }

        return new YearStep(
                portfolio.withCash(portfolio.cash().add(yearFlows.subtract(planned))),
                yearFlows,
                ZERO,
                ZERO,
                false);
    }

    private static MoneyAmount capitalGainsTax(MoneyAmount investedSold, BigDecimal rate) {
        if (investedSold.isZero() || rate.signum() == 0) {
            return ZERO;
        }
        return investedSold.adjust(ONE, rate);
    }

    private static void validateReturns(
            Scenario scenario, YearPlan plan, List<YearReturns> returns) {
        if (plan.startYear() != scenario.now().getYear()
                || plan.yearCount() != scenario.endYear() - scenario.now().getYear() + 1) {
            throw new IllegalArgumentException("YearPlan does not match Scenario horizon");
        }
        if (returns.size() != plan.yearCount()) {
            throw new IllegalArgumentException(MessageFormat.format(
                    "Expected {0} yearly returns, got {1}",
                    plan.yearCount(),
                    returns.size()));
        }
    }

    private static Portfolio deployExcessCash(Portfolio p, Scenario scenario) {
        final var targetCash = cashTarget(p.total(), scenario.cashBuffer());
        if (p.cash().amount().compareTo(targetCash.amount()) <= 0
                || scenario.investedWeight().signum() == 0) {
            return p;
        }

        final var excess = p.cash().subtract(targetCash);
        final var investedWeight = scenario.investedWeight();
        final var usAdd = excess.adjust(investedWeight, scenario.usWeight());
        final var exUsAdd = excess.adjust(investedWeight, scenario.exUsWeight());
        final var bondsAdd = excess.adjust(investedWeight, scenario.bondsWeight());
        final var emAdd = excess.subtract(usAdd).subtract(exUsAdd).subtract(bondsAdd);

        return new Portfolio(
                p.us().add(usAdd),
                p.exUs().add(exUsAdd),
                p.em().add(emAdd),
                p.bonds().add(bondsAdd),
                targetCash);
    }

    private static Portfolio applyReturns(Portfolio p, YearReturns r) {
        return new Portfolio(
                p.us().adjust(ONE, ONE.add(r.us(), C)),
                p.exUs().adjust(ONE, ONE.add(r.exUs(), C)),
                p.em().adjust(ONE, ONE.add(r.em(), C)),
                p.bonds().adjust(ONE, ONE.add(r.bonds(), C)),
                p.cash().adjust(ONE, ONE.add(r.cash(), C)));
    }

    private static Withdrawal withdraw(
            Portfolio p,
            MoneyAmount amount,
            MoneyAmount cashBuffer) {

        if (amount.isZero() || p.total().isZero()) {
            return new Withdrawal(p, ZERO);
        }

        var need = amount.min(p.total());
        final var afterTotal = p.total().subtract(need);
        final var desiredCash = cashTarget(afterTotal, cashBuffer);

        final var maxFromCash = p.cash().subtract(desiredCash).max(ZERO);
        final var fromCash = need.min(maxFromCash);
        var cash = p.cash().subtract(fromCash);
        need = need.subtract(fromCash);

        if (need.isZero()) {
            return new Withdrawal(new Portfolio(p.us(), p.exUs(), p.em(), p.bonds(), cash), ZERO);
        }

        final var invested = p.us().add(p.exUs()).add(p.em()).add(p.bonds());
        if (invested.isZero()) {
            return new Withdrawal(
                    new Portfolio(ZERO, ZERO, ZERO, ZERO, cash.subtract(need).max(ZERO)),
                    ZERO);
        }

        final var sell = need.min(invested);
        final var usSell = p.us().adjust(invested.amount(), sell.amount());
        final var exUsSell = p.exUs().adjust(invested.amount(), sell.amount());
        final var bondsSell = p.bonds().adjust(invested.amount(), sell.amount());
        final var emSell = sell.subtract(usSell).subtract(exUsSell).subtract(bondsSell);

        cash = cash.subtract(need.subtract(sell)).max(ZERO);

        return new Withdrawal(
                new Portfolio(
                        p.us().subtract(usSell).max(ZERO),
                        p.exUs().subtract(exUsSell).max(ZERO),
                        p.em().subtract(emSell).max(ZERO),
                        p.bonds().subtract(bondsSell).max(ZERO),
                        cash),
                sell);
    }

    private static MoneyAmount cashTarget(MoneyAmount total, MoneyAmount cashBuffer) {
        if (total.isZero()) {
            return ZERO;
        }
        return cashBuffer.min(total);
    }

    private static MoneyAmount flowsInYear(
            List<Future.CashFlow> flows, int year, YearMonth now, int endYear) {
        final var lastMonth = year == endYear ? 6 : 12;
        var sum = ZERO;
        for (var month = 1; month <= lastMonth; month++) {
            final var ym = YearMonth.of(year, month);
            if (!ym.isAfter(now)) {
                continue;
            }
            sum = sum.add(flowAt(flows, ym));
        }
        return sum;
    }

    private static MoneyAmount flowAt(List<Future.CashFlow> flows, YearMonth ym) {
        return flows.stream()
                .filter(cf -> !ym.isBefore(cf.start()) && !ym.isAfter(cf.end()))
                .map(cf -> new MoneyAmount(cf.amount(), USD))
                .reduce(ZERO, MoneyAmount::add);
    }

    private static int withdrawalMonths(int year, YearMonth now, int endYear) {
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

    public record YearPlan(
            int startYear,
            int[] months,
            MoneyAmount[] flows,
            MoneyAmount[] planned) {

        public int yearCount() {
            return this.months.length;
        }
    }

    public record Scenario(
            YearMonth now,
            int endYear,
            Portfolio start,
            MoneyAmount annualWithdrawal,
            YearReturns expectedReturns,
            BigDecimal usWeight,
            BigDecimal exUsWeight,
            BigDecimal emWeight,
            BigDecimal bondsWeight,
            BigDecimal investedWeight,
            MoneyAmount cashBuffer,
            List<Future.CashFlow> flows,
            BigDecimal capitalGainsTaxRate,
            CAEYSafeWithdrawalRate.WithdrawalDetail calc) {

    }

    private record Withdrawal(Portfolio portfolio, MoneyAmount investedSold) {

    }

    private record YearStep(
            Portfolio portfolio,
            MoneyAmount flows,
            MoneyAmount withdrawn,
            MoneyAmount investedSold,
            boolean ruined) {

    }

    public record Portfolio(
            MoneyAmount us,
            MoneyAmount exUs,
            MoneyAmount em,
            MoneyAmount bonds,
            MoneyAmount cash) {

        public MoneyAmount total() {
            return this.us.add(this.exUs).add(this.em).add(this.bonds).add(this.cash);
        }

        public Portfolio withCash(MoneyAmount newCash) {
            return new Portfolio(this.us, this.exUs, this.em, this.bonds, newCash);
        }
    }

    public record YearRow(
            int year,
            MoneyAmount flows,
            MoneyAmount withdrawn,
            MoneyAmount endTotal,
            Portfolio parts) {

    }

}
