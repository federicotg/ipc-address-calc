/*
 * Copyright (C) 2025 fede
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

import com.diogonunes.jcolor.Ansi;
import com.diogonunes.jcolor.AnsiFormat;
import com.diogonunes.jcolor.Attribute;
import java.math.BigDecimal;
import static java.math.BigDecimal.ONE;
import java.math.RoundingMode;
import java.text.MessageFormat;
import java.time.LocalDate;
import java.time.Period;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.fede.calculator.money.Currency;
import org.fede.calculator.money.Inflation;
import org.fede.calculator.money.MoneyAmount;
import static org.fede.calculator.money.Currency.USD;
import org.fede.calculator.money.ForeignExchanges;
import static org.fede.calculator.money.MathConstants.C;
import org.fede.calculator.money.SlidingWindow;
import org.fede.calculator.money.series.MoneyAmountSeries;
import org.fede.calculator.money.series.SeriesReader;
import org.fede.calculator.money.series.YearMonthUtil;

/**
 *
 * @author fede
 */
public class Fire {

    private static final DateTimeFormatter DF = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG)
            .withLocale(Locale.ENGLISH);

    private final Format format;
    private final Series series;
    private final Console console;
    private final LastAmounts last = new LastAmounts();

    public Fire(Format format, Series series, Console console) {
        this.format = format;
        this.series = series;
        this.console = console;
    }

    public void fi() {

        final var budgets = this.budgets();
        final var totalSavings = this.series.currentSavingsUSD();

        this.console.appendLine(this.format.subtitle("Retirement Monthly Average Spending"));

        final var currentCash = this.series.realSavings(AssetClass.CASH).getAmount(YearMonth.now());

        this.conceptLine("Essential", budgets.essential());

        this.console.appendLine("");

        this.conceptLine("Future Essential",
                budgets.essential(),
                this.format.currency(
                        ForeignExchanges.getMoneyAmountForeignExchange(USD, Currency.ARS)
                                .apply(budgets.essential(), YearMonth.now()), 18)
        );

        this.console.appendLine(this.format.subtitle("Savings"));

        this.conceptLine("Current", totalSavings);

        var allEquity = this.series.realSavings(AssetClass.EQUITY).getAmount(YearMonth.now());
        var sp500 = this.last.lastAmount(Currency.CSPX);
        var nonSP500 = allEquity.subtract(sp500);

        var totalSavingAndMetals = totalSavings;
        this.console.appendLine("");

        this.compositionLine("SP500", sp500, totalSavingAndMetals);
        this.compositionLine("Other Equity", nonSP500, totalSavingAndMetals);
        this.compositionLine("Cash", currentCash, totalSavingAndMetals);
        this.console.appendLine(
                this.format.text("Deposit", 21),
                this.format.currency(
                        currentCash
                                .add(Future.severance(BigDecimal.valueOf(66).movePointLeft(2)).getTotal())
                                .subtract(new MoneyAmount(BigDecimal.valueOf(60000L), USD)),
                        16));

        this.console.appendLine(this.format.subtitle("Income"));

        final var sev = Future.severance();

        this.coveredCashLine("Current cash", currentCash, budgets.everything());
        this.coveredCashLine(" ? Current cash & sev.", currentCash
                .add(sev.getTotal()), budgets.everything(), false);

    }

    private void spendingReport(String title, BigDecimal wr, MoneyAmount totalPortfolioValue) {
        final int col = 20;
        final var spending = totalPortfolioValue
                .adjust(ONE, wr.divide(BigDecimal.valueOf(12L), C));

        this.console.appendLine(MessageFormat.format("{0}{1} ARS {2}{3}",
                this.format.text(title, col),
                this.format.currency(spending, col),
                this.format.text(
                        this.format.currencyShort(
                                ForeignExchanges.getForeignExchange(USD, Currency.ARS).exchange(spending, Currency.ARS, YearMonth.now()).amount()),
                        8),
                this.format.percent(wr, 6)
        ));

    }

    public void re(boolean detail) {

        final var unlp = this.series.incomeSource(IncomeSeries.UNLP);
        final var initialMonth = unlp.yearMonthStream()
                .filter(ym -> !unlp.getAmountOrElseZero(ym).isZero())
                .findFirst()
                .get().plusMonths(-1);
        final var worked = initialMonth.until(YearMonth.now(), ChronoUnit.MONTHS);

        final BigDecimal[] result = BigDecimal.valueOf((30L * 12L) - worked)
                .divideAndRemainder(BigDecimal.valueOf(12L));

        this.console.appendLine(MessageFormat.format(
                "Worked since {3} {0} years and {1} months. {2} months left ({4} years and {5} months).",
                Math.floorDiv(worked, 12),
                Math.floorMod(worked, 12),
                (30L * 12L) - worked,
                initialMonth.toString(),
                result[0],
                result[1])
        );

        final var budgets = this.budgets();
        final var now = YearMonth.now();
        final var equity = this.last.last();
        final var cash = this.series.realSavings(AssetClass.CASH).getAmount(now);
        final var bonds = this.series.realSavings(AssetClass.BONDS).getAmountOrElseZero(now);
        final var swr = new CAEYSafeWithdrawalRate();
        final var calc = swr.detail(equity.us(), equity.exUs(), equity.em(), bonds, cash);
        final var currentSavings = this.series.currentSavingsUSD();

        if (detail) {
            this.withdrawalDetail(calc, currentSavings, budgets.essential(), budgets.everything());
        }

        this.spendingReport("Preservation", calc.withdrawalRate(), calc.virtualPortfolio());
        this.spendingReport(
                MessageFormat.format("Until {0}", calc.endYear()),
                calc.finiteHorizonRate(),
                calc.virtualPortfolio());

        final var percents = this.percents(calc.withdrawalRate(), calc.finiteHorizonRate());

        this.console.appendLine("");

        final var alreadyThere = Attribute.GREEN_TEXT();
        final var withGrowth = Attribute.BRIGHT_YELLOW_TEXT();
        final var farAway = Attribute.RED_TEXT();

        this.console.appendLine(
                Stream.concat(
                        Stream.of(this.format.text("Spending", 12)),
                        percents.stream()
                                .map(pct -> this.format.center(this.format.percent(pct), 8)))
                        .collect(Collectors.joining()));
        this.spendingAmounts(budgets)
                .stream()
                .map(monthlySpending
                        -> this.retirementWithdrawalRow(
                                monthlySpending,
                                currentSavings,
                                calc.virtualPortfolio(),
                                percents,
                                alreadyThere,
                                withGrowth,
                                farAway,
                                budgets
                        ))
                .forEach(this.console::appendLine);

        this.conceptLine("Essential", budgets.essential(), "✅");
        this.conceptLine("Everything", budgets.everything(), "✅✅");

        final var preservationMonthly = this.monthlyFromRate(calc.virtualPortfolio(), calc.withdrawalRate());
        final var untilMonthly = calc.finiteHorizonMonthly();
        final var untilLabel = MessageFormat.format("Until {0}", calc.endYear());

        this.console.appendLine(this.format.subtitle("Monthly Gap"));
        this.gapMatrix(
                "Preservation",
                untilLabel,
                preservationMonthly.subtract(budgets.essential()),
                preservationMonthly.subtract(budgets.everything()),
                untilMonthly.subtract(budgets.essential()),
                untilMonthly.subtract(budgets.everything()),
                false);

        this.console.appendLine(this.format.subtitle("Portfolio Gap"));
        final var portfolio = calc.virtualPortfolio();
        this.gapMatrix(
                "Preservation",
                untilLabel,
                portfolio.subtract(this.requiredPortfolio(budgets.essential(), calc.withdrawalRate())),
                portfolio.subtract(this.requiredPortfolio(budgets.everything(), calc.withdrawalRate())),
                portfolio.subtract(this.requiredPortfolio(budgets.essential(), calc.finiteHorizonRate())),
                portfolio.subtract(this.requiredPortfolio(budgets.everything(), calc.finiteHorizonRate())),
                true);

    }

    private MoneyAmount monthlyFromRate(MoneyAmount portfolio, BigDecimal annualRate) {
        return portfolio.adjust(ONE, annualRate.divide(BigDecimal.valueOf(12L), C));
    }

    private MoneyAmount requiredPortfolio(MoneyAmount monthlySpending, BigDecimal annualRate) {
        return new MoneyAmount(
                monthlySpending.amount()
                        .multiply(BigDecimal.valueOf(12L), C)
                        .divide(annualRate, C),
                monthlySpending.currency());
    }

    private void gapMatrix(
            String row1Label,
            String row2Label,
            MoneyAmount r1Essential,
            MoneyAmount r1Everything,
            MoneyAmount r2Essential,
            MoneyAmount r2Everything,
            boolean shortCurrency) {

        final int labelCol = 16;
        final int valueCol = 14;

        this.console.appendLine(
                this.format.text("", labelCol),
                this.format.center("Essential", valueCol),
                this.format.center("Everything", valueCol));

        this.gapMatrixRow(row1Label, r1Essential, r1Everything, labelCol, valueCol, shortCurrency);
        this.gapMatrixRow(row2Label, r2Essential, r2Everything, labelCol, valueCol, shortCurrency);
    }

    private void gapMatrixRow(
            String label,
            MoneyAmount essentialGap,
            MoneyAmount everythingGap,
            int labelCol,
            int valueCol,
            boolean shortCurrency) {
        this.console.appendLine(
                this.format.text(label, labelCol),
                this.gapCell(essentialGap, valueCol, shortCurrency),
                this.gapCell(everythingGap, valueCol, shortCurrency));
    }

    private String gapCell(MoneyAmount gap, int width, boolean shortCurrency) {
        if (shortCurrency) {
            return this.format.center(
                    this.format.currencyShort(gap.amount()),
                    width,
                    gap.amount().signum() >= 0 ? Format.PROFIT_FORMAT : Format.LOSS_FORMAT);
        }
        return this.format.currencyPL(gap.amount(), width);
    }

    public void fiReport() {
        this.title();
        this.fi();

    }

    public void reReport(boolean detail) {
        this.title();
        this.re(detail);

    }

    private void title() {
        this.console.appendLine(this.format.title("F.I.R.E."));
    }

    public void fire(boolean detail) {

        this.title();

        this.fi();
        this.re(detail);
        this.milestones();

    }

    /**
     * Three accumulation milestones: expected annual returns vs savings,
     * cumulative market gains vs cumulative contributions, and FI coverage.
     */
    private void milestones() {
        final var now = YearMonth.now();
        final var limit = Inflation.usdInflation().getTo();
        final var budgets = this.budgets();
        final var equity = this.last.last();
        final var cash = this.series.realSavings(AssetClass.CASH).getAmount(now);
        final var bonds = this.series.realSavings(AssetClass.BONDS).getAmountOrElseZero(now);
        final var calc = new CAEYSafeWithdrawalRate()
                .detail(equity.us(), equity.exUs(), equity.em(), bonds, cash);

        final var portfolio = this.series.realSavings().getAmountOrElseZero(limit);
        final var contributions = this.series.realNetSavings();
        final var annualContrib = this.trailingSum(contributions, limit, 12);
        final var expectedReturn = calc.discountRate();
        final var expectedAnnualGain = portfolio.adjust(ONE, expectedReturn);

        this.console.appendLine(this.format.subtitle("Milestones"));

        this.console.appendLine(this.format.subtitle("1. Annual crossover"));
        this.paramLine("Portfolio", this.format.currency(portfolio, 22));
        this.paramLine("Trailing 12m contributions", this.format.currency(annualContrib, 22));
        this.paramLine("Expected real return", this.format.percent(expectedReturn, 12));
        this.paramLine("Expected annual gain", this.format.currency(expectedAnnualGain, 22));

        if (expectedReturn.signum() > 0 && annualContrib.amount().signum() > 0) {
            final var crossover = new MoneyAmount(
                    annualContrib.amount().divide(expectedReturn, C),
                    portfolio.currency());
            final var gap = portfolio.subtract(crossover);
            final var ratio = expectedAnnualGain.amount().divide(annualContrib.amount(), C);
            this.paramLine("Crossover portfolio P*", this.format.currency(crossover, 22));
            this.paramLine("Gap to P*", this.format.currencyPL(gap.amount(), 22));
            this.paramLine("Gain / contributions", this.format.percent(ratio, 12));
            this.paramLine(
                    "Status",
                    gap.amount().signum() >= 0
                    ? "expected returns exceed contributions"
                    : "still contribution-driven");
        }

        this.console.appendLine(this.format.subtitle("2. Cumulative crossover"));
        final var cumulative = this.cumulativeCrossover();
        this.paramLine("Since", cumulative.from().toString());
        this.paramLine("Cumulative contributions", this.format.currency(cumulative.contributions(), 22));
        this.paramLine("Cumulative market gains", this.format.currencyPL(cumulative.gains().amount(), 22));
        if (!cumulative.contributions().isZero()) {
            this.paramLine(
                    "Gains / contributions",
                    this.format.percent(
                            cumulative.gains().amount().divide(cumulative.contributions().amount(), C),
                            12));
        }
        if (cumulative.crossedAt() != null) {
            this.paramLine("Crossed at", cumulative.crossedAt().toString());
            this.paramLine("Status", "market gains exceed contributions");
        } else {
            final var shortfall = cumulative.contributions().subtract(cumulative.gains());
            this.paramLine("Shortfall", this.format.currency(shortfall, 22));
            this.paramLine("Status", "not yet — contributions still ahead");
        }

        this.console.appendLine(this.format.subtitle("3. Financial independence"));
        final var preservationMonthly = this.monthlyFromRate(calc.virtualPortfolio(), calc.withdrawalRate());
        final var untilMonthly = calc.finiteHorizonMonthly();
        this.paramLine("Preservation monthly", this.format.currency(preservationMonthly, 22));
        this.paramLine(
                MessageFormat.format("Until {0} monthly", calc.endYear()),
                this.format.currency(untilMonthly, 22));
        this.paramLine("Essential", this.format.currency(budgets.essential(), 22));
        this.paramLine("Everything", this.format.currency(budgets.everything(), 22));

        this.fiStatusLine("Preservation / Essential", preservationMonthly, budgets.essential());
        this.fiStatusLine("Preservation / Everything", preservationMonthly, budgets.everything());
        this.fiStatusLine(
                MessageFormat.format("Until {0} / Essential", calc.endYear()),
                untilMonthly,
                budgets.essential());
        this.fiStatusLine(
                MessageFormat.format("Until {0} / Everything", calc.endYear()),
                untilMonthly,
                budgets.everything());
    }

    private void fiStatusLine(String label, MoneyAmount sustainable, MoneyAmount spending) {
        final var covered = sustainable.amount().compareTo(spending.amount()) >= 0;
        final var gap = sustainable.subtract(spending);
        this.paramLine(
                label,
                covered
                ? "reached  " + this.format.currencyPL(gap.amount(), 14)
                : "gap      " + this.format.currencyPL(gap.amount(), 14));
    }

    private MoneyAmount trailingSum(MoneyAmountSeries series, YearMonth end, int months) {
        var total = MoneyAmount.zero(USD);
        for (var i = 0; i < months; i++) {
            total = total.add(series.getAmountOrElseZero(end.minusMonths(i)));
        }
        return total;
    }

    private CumulativeCrossover cumulativeCrossover() {
        final var savings = this.series.realSavings();
        final var contributions = this.series.realNetSavings();
        final var change = new SlidingWindow(1).change(savings);

        final var from = YearMonthUtil.max(change.getFrom(), contributions.getFrom());
        final var to = YearMonthUtil.min(
                Inflation.usdInflation().getTo(),
                YearMonthUtil.min(savings.getTo(), contributions.getTo()));

        var cumContrib = MoneyAmount.zero(USD);
        var cumGains = MoneyAmount.zero(USD);
        YearMonth crossedAt = null;

        for (var ym = from; !ym.isAfter(to); ym = ym.plusMonths(1)) {
            final var contrib = contributions.getAmountOrElseZero(ym);
            final var gains = change.getAmountOrElseZero(ym).subtract(contrib);
            cumContrib = cumContrib.add(contrib);
            cumGains = cumGains.add(gains);
            if (crossedAt == null && cumGains.amount().compareTo(cumContrib.amount()) > 0) {
                crossedAt = ym;
            }
        }

        return new CumulativeCrossover(from, cumContrib, cumGains, crossedAt);
    }

    private record CumulativeCrossover(
            YearMonth from,
            MoneyAmount contributions,
            MoneyAmount gains,
            YearMonth crossedAt) {

    }

    private void withdrawalDetail(
            CAEYSafeWithdrawalRate.WithdrawalDetail calc,
            MoneyAmount portfolio,
            MoneyAmount essentialMonthly,
            MoneyAmount totalMonthly) {
        final var green = new AnsiFormat(Attribute.GREEN_TEXT());
        final var yellow = new AnsiFormat(Attribute.BRIGHT_YELLOW_TEXT());

        this.console.appendLine(this.format.subtitle("SWR"));
        this.paramLine("a", this.format.percent(calc.a(), 12));
        this.paramLine("b", this.format.number(calc.b(), 12));
        this.paramLine("CAPE US", this.format.number(calc.cape(), 12) + this.format.percent(calc.usWeight(), 10));
        this.paramLine("CAPE ex-US", this.format.number(calc.capeExUs(), 12) + this.format.percent(calc.exUsWeight(), 10));
        this.paramLine("CAPE EM", this.format.number(calc.capeEmerging(), 12) + this.format.percent(calc.emWeight(), 10));
        this.paramLine("CAPE", this.format.number(calc.blendedCape(), 12));
        this.paramLine("a + b / CAPE", this.format.percent(calc.capeFormula(), 12));
        this.paramLine("Expected inflation", this.format.percent(calc.expectedInflation(), 12));
        this.paramLine("Bond nominal yield", this.format.percent(calc.bondNominalYield(), 12));
        this.paramLine("Cash real yield", this.format.percent(calc.cashRealYield(), 12) + this.format.percent(calc.cashWeight(), 10));
        this.paramLine("Bonds real yield", this.format.percent(calc.bondsRealYield(), 12) + this.format.percent(calc.bondsWeight(), 10));
        this.paramLine("Discount rate", this.format.percent(calc.discountRate(), 12));
        this.paramLine("Withdrawal rate", this.format.percent(calc.withdrawalRate(), 12));
        this.paramLine("Future cash flows", this.format.currency(calc.futureIncome(), 22));
        final var cashFlowPVs = Future.expectedWealthDetails(calc.discountRate());
        this.cashFlowPresentValueByGroup(cashFlowPVs)
                .forEach((group, presentValue) -> this.compositionLine(
                "  " + group,
                presentValue,
                calc.futureIncome()));
        this.paramLine("Horizon end year", this.format.number(BigDecimal.valueOf(calc.endYear()), 12));
        this.paramLine("Horizon months", this.format.number(BigDecimal.valueOf(calc.months()), 12));
        this.paramLine("Finite-horizon rate", this.format.percent(calc.finiteHorizonRate(), 12));
        this.paramLine("Finite-horizon monthly", this.format.currency(calc.finiteHorizonMonthly(), 22));
        this.console.appendLine(
                this.format.text("Portfolio", 28, green),
                Ansi.colorize(this.format.currency(portfolio, 22), green));
        final var cashFlowTotals = this.cashFlowPresentValueTotals(cashFlowPVs);

        this.paramLine("Gross CF / Portfolio", this.format.percent(
                cashFlowTotals.gross().divide(portfolio.amount(), C),
                12));

        this.paramLine("Positive CF / Portfolio", this.format.percent(
                cashFlowTotals.positive().divide(portfolio.amount(), C),
                12));

        this.paramLine("Negative CF / Portfolio", this.format.percent(
                cashFlowTotals.negative().divide(portfolio.amount(), C),
                12));

        final var essentialExpensePV = Future.presentValueOfAnnuity(
                essentialMonthly,
                YearMonth.now().plusMonths(1),
                YearMonth.of(calc.endYear(), 6),
                calc.discountRate());

        this.paramLine("Curr. Ess. Coverage", this.format.percent(
                portfolio.amount()
                        .divide(essentialExpensePV.amount()
                                .add(cashFlowTotals.negative(), C), C),
                12));

        final var totalExpensePV = Future.presentValueOfAnnuity(
                totalMonthly,
                YearMonth.now().plusMonths(1),
                YearMonth.of(calc.endYear(), 6),
                calc.discountRate());

        this.paramLine("Curr. Tot. Coverage", this.format.percent(
                portfolio.amount()
                        .divide(totalExpensePV.amount()
                                .add(cashFlowTotals.negative()), C),
                12));

        final var certainCashFlowPVs = Future.expectedWealthDetails(calc.discountRate(), true);
        final var certainCashFlowTotals = this.cashFlowPresentValueTotals(certainCashFlowPVs);

        this.paramLine("Immediate Liq. Coverage", this.format.percent(
                portfolio.amount()
                        .add(certainCashFlowTotals.positive(), C)
                        .divide(totalExpensePV.amount()
                                .add(cashFlowTotals.negative()), C),
                12));

        this.paramLine("Net Ess. Coverage", this.format.percent(
                cashFlowTotals.positive()
                        .add(portfolio.amount(), C)
                        .divide(essentialExpensePV.amount()
                                .add(cashFlowTotals.negative(), C), C),
                12));

        this.paramLine("Net Tot. Coverage", this.format.percent(
                cashFlowTotals.positive()
                        .add(portfolio.amount(), C)
                        .divide(totalExpensePV.amount()
                                .add(cashFlowTotals.negative(), C), C),
                12));

        this.console.appendLine(
                this.format.text("Virtual portfolio", 28, yellow),
                Ansi.colorize(this.format.currency(calc.virtualPortfolio(), 22), yellow));
        this.compositionLine("  US equity", calc.virtualUsEquity(), calc.virtualPortfolio());
        this.compositionLine("  Dev. ex-US", calc.virtualDevExUs(), calc.virtualPortfolio());
        this.compositionLine("  Emerging", calc.virtualEmerging(), calc.virtualPortfolio());
        this.compositionLine("  Bonds", calc.virtualBonds(), calc.virtualPortfolio());
        this.compositionLine("  Cash", calc.virtualCash(), calc.virtualPortfolio());
    }

    private Map<String, MoneyAmount> cashFlowPresentValueByGroup(
            List<Future.CashFlowPresentValue> cashFlowPVs) {
        return cashFlowPVs.stream()
                .collect(Collectors.groupingBy(
                        pv -> pv.group() == null ? "Ungrouped" : pv.group(),
                        Collectors.mapping(
                                Future.CashFlowPresentValue::presentValue, 
                                Collectors.reducing(MoneyAmount.zero(USD), MoneyAmount::add))));
    }

    private CashFlowPresentValueTotals cashFlowPresentValueTotals(
            List<Future.CashFlowPresentValue> cashFlowPVs) {
        final var zero = MoneyAmount.zero(USD);
        final var pvPositive = cashFlowPVs.stream()
                .map(Future.CashFlowPresentValue::presentValue)
                .filter(pv -> pv.amount().signum() > 0)
                .reduce(zero, MoneyAmount::add)
                .amount();
        final var pvNegativeAbs = cashFlowPVs.stream()
                .map(Future.CashFlowPresentValue::presentValue)
                .filter(pv -> pv.amount().signum() < 0)
                .reduce(zero, MoneyAmount::add)
                .amount()
                .abs();
        return new CashFlowPresentValueTotals(pvPositive, pvNegativeAbs);
    }

    private record CashFlowPresentValueTotals(BigDecimal positive, BigDecimal negative) {

        public BigDecimal gross() {
            return this.positive.add(this.negative);
        }

    }

    private void paramLine(String label, String value) {
        this.console.appendLine(this.format.text(label, 28), value);
    }

    private void compositionLine(String categoryName, MoneyAmount amount, MoneyAmount total) {
        this.console.appendLine(MessageFormat.format(
                "{0} {1} {2}",
                this.format.text(categoryName, 21),
                this.format.text(
                        this.format.currencyShort(amount.amount()),
                        8,
                        amount.amount().signum() < 0
                        ? Format.LOSS_FORMAT
                        : Format.PROFIT_FORMAT),
                this.format.percent(amount.amount().divide(total.amount(), C), 10)));
    }

    private void coveredCashLine(String name, MoneyAmount amount, MoneyAmount essential) {
        this.coveredCashLine(name, amount, essential, true);
    }

    private void coveredCashLine(String name, MoneyAmount amount, MoneyAmount essential, boolean singular) {
        final var coveredMonths = amount
                .adjust(essential.amount(), ONE)
                .amount();

        final BigDecimal[] result = coveredMonths
                .divideAndRemainder(BigDecimal.valueOf(12L));

        final var moment = LocalDate.now()
                .plusDays(coveredMonths.multiply(BigDecimal.valueOf(30L)).intValue());

        this.console.appendLine(
                MessageFormat.format(
                        "{3} " + (singular ? "covers" : "cover") + " essentials for {0} years and {1} months until {2}, age {4}.",
                        result[0],
                        result[1].setScale(0, RoundingMode.FLOOR),
                        DF.format(moment),
                        name,
                        Period.between(SeriesReader.readDate("dob"), moment).getYears()
                ));
    }

    private List<BigDecimal> percents(BigDecimal withdrawalRate, BigDecimal finiteHorizonRate) {

        return List.of(withdrawalRate, finiteHorizonRate);

    }

    private List<BigDecimal> spendingAmounts(SpendingBudgets budgets) {

        final var fireFrom = SeriesReader.readInt("fire.from");
        final var fireTo = SeriesReader.readInt("fire.to");

        return Stream.concat(
                budgets.asStream(),
                IntStream.iterate(fireFrom, i -> i <= fireTo, i -> i += 100)
                        .mapToObj(BigDecimal::valueOf))
                .sorted()
                .toList();
    }

    private SpendingBudgets budgets() {

        final var lastMonth = YearMonth.now().plusMonths(-1);

        final var spendingTiers = new Future(series).retirementSpending();
        final var essential = spendingTiers.get(ExpenseTier.ESSENTIAL).getAmount(lastMonth);
        final var everything = spendingTiers.get(ExpenseTier.DISCRETIONARY).getAmount(lastMonth)
                .add(essential)
                .add(spendingTiers.get(ExpenseTier.LUXURY).getAmount(lastMonth));

        return new SpendingBudgets(
                essential, everything
        );
    }

    private void conceptLine(String label, MoneyAmount value) {
        this.conceptLine(label, value, "");
    }

    private void conceptLine(String label, MoneyAmount value, String extra) {
        this.console.appendLine(
                this.format.text(label, 30),
                this.format.currency(value, 12),
                " ", extra);
    }

    private String retirementWithdrawalRow(
            BigDecimal monthlySpending,
            MoneyAmount currentPortfolioSize,
            MoneyAmount plusCurrentlyEstimated,
            List<BigDecimal> percents,
            Attribute alreadyThere,
            Attribute withGrowth,
            Attribute farAway,
            SpendingBudgets budgets) {
        final var annualSpendingFromPortfolio = monthlySpending
                .multiply(BigDecimal.valueOf(12l), C);

        final Attribute textStyle = budgets
                .asStream()
                .anyMatch(b -> b.compareTo(monthlySpending) == 0)
                ? Attribute.BOLD()
                : Attribute.DIM();

        return this.format.text(
                this.format.currency(monthlySpending),
                12,
                new AnsiFormat(textStyle))
                + percents.stream()
                        .map(percent -> annualSpendingFromPortfolio.divide(percent, C))
                        .map(portfolioLevel -> this.coloredAmount(
                                portfolioLevel,
                                currentPortfolioSize,
                                plusCurrentlyEstimated,
                                alreadyThere,
                                withGrowth,
                                farAway))
                        .collect(Collectors.joining());
    }

    private String coloredAmount(
            BigDecimal amount,
            MoneyAmount currentPortfolioSize,
            MoneyAmount plusCurrentlyEstimated,
            Attribute alreadyThere,
            Attribute withGrowth,
            Attribute farAway) {

        final var cols = 8;

        if (amount.compareTo(currentPortfolioSize.amount()) <= 0) {
            return this.format.center(this.format.currencyShort(amount), cols, new AnsiFormat(alreadyThere));
        } else if (amount.compareTo(plusCurrentlyEstimated.amount()) <= 0) {
            return this.format.center(this.format.currencyShort(amount), cols, new AnsiFormat(withGrowth));
        } else {
            return this.format.center(this.format.currencyShort(amount), cols, new AnsiFormat(farAway));
        }
    }

}
