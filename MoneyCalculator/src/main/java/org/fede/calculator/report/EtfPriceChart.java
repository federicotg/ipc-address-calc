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
import static java.math.BigDecimal.ZERO;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static java.util.stream.Collectors.groupingBy;
import org.fede.calculator.chart.ChartSeriesMapper;
import org.fede.calculator.chart.ChartStyle;
import org.fede.calculator.chart.Scale;
import org.fede.calculator.chart.TimeSeriesChart;
import org.fede.calculator.chart.ValueFormat;
import org.fede.calculator.money.Currency;
import static org.fede.calculator.money.Currency.USD;
import org.fede.calculator.money.ForeignExchanges;
import org.fede.calculator.money.MathConstants;
import org.fede.calculator.money.MoneyAmount;
import org.fede.calculator.money.series.Investment;
import org.jfree.data.time.TimeSeries;

/**
 *
 * @author fede
 */
public class EtfPriceChart {

    private final Series series;

    public EtfPriceChart(Series series) {
        this.series = series;
    }

    /**
     * Market USD price vs cumulative average purchase price of lots still open
     * today (same basis as {@code dca}), with buy quantity labels.
     */
    public void create(Currency etf) {
        final var lots = this.series.getInvestments()
                .stream()
                .filter(investment -> investment.getCurrency() == etf)
                .filter(investment -> investment.isCurrent(LocalDate.now()))
                .sorted(Comparator.comparing(Investment::getInitialDate))
                .toList();
        if (lots.isEmpty()) {
            return;
        }

        final var fx = ForeignExchanges.getForeignExchange(etf, USD);
        final var from = YearMonth.from(lots.getFirst().getInitialDate());
        final var to = fx.getTo();
        final var prices = this.marketPrices(etf, from, to);
        final var avgCost = this.cumulativeAverageCost(lots, from, to);
        final var labels = this.purchaseLabels(etf, prices);

        new TimeSeriesChart(new ChartStyle(ValueFormat.CURRENCY_DECIMALS, Scale.LINEAR))
                .createFromTimeSeries(
                        etf.name() + " Price vs Avg Cost",
                        List.of(prices, avgCost),
                        USD,
                        labels,
                        "etf-" + etf.name().toLowerCase() + "-usd");
    }

    private TimeSeries marketPrices(Currency etf, YearMonth from, YearMonth to) {
        final var fx = ForeignExchanges.getForeignExchange(etf, USD);
        final var oneShare = new MoneyAmount(BigDecimal.ONE, etf);
        final var prices = new TimeSeries("Market");
        final var start = from.isBefore(fx.getFrom()) ? fx.getFrom() : from;
        final var end = to.isAfter(fx.getTo()) ? fx.getTo() : to;

        for (var ym = start; !ym.isAfter(end); ym = ym.plusMonths(1)) {
            if (fx.hasRate(ym)) {
                prices.add(ChartSeriesMapper.day(ym), fx.exchange(oneShare, USD, ym).amount());
            }
        }
        return prices;
    }

    private TimeSeries cumulativeAverageCost(
            List<Investment> lots,
            YearMonth from,
            YearMonth to) {
        final var avgCost = new TimeSeries("Avg Cost");
        for (var ym = from; !ym.isAfter(to); ym = ym.plusMonths(1)) {
            final var end = ym.atEndOfMonth();
            var cost = ZERO;
            var quantity = ZERO;
            for (var lot : lots) {
                if (lot.getInitialDate().isAfter(end)) {
                    break;
                }
                cost = cost.add(lot.getIn().getMoneyAmount(USD).amount());
                quantity = quantity.add(lot.getInvestment().getAmount());
            }
            if (quantity.signum() > 0) {
                avgCost.add(ChartSeriesMapper.day(ym), cost.divide(quantity, MathConstants.C));
            }
        }
        return avgCost;
    }

    private Map<LocalDate, String> purchaseLabels(Currency etf, TimeSeries prices) {
        var buysByDate = this.series.getInvestments().stream()
                .filter(investment -> investment.getCurrency() == etf)
                .collect(groupingBy(Investment::getInitialDate));

        var labels = new HashMap<LocalDate, String>();
        for (var entry : buysByDate.entrySet()) {
            var date = entry.getKey();
            var buys = entry.getValue();
            var quantity = buys.stream()
                    .map(investment -> investment.getInvestment().getAmount())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (quantity.signum() == 0) {
                continue;
            }
            labels.put(date, quantity.stripTrailingZeros().toPlainString());

            var period = ChartSeriesMapper.day(date);
            if (prices.getDataItem(period) == null) {
                var usd = buys.stream()
                        .map(investment -> investment.getIn().getMoneyAmount(USD).amount())
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                prices.add(period, usd.divide(quantity, MathConstants.C));
            }
        }
        return labels;
    }

}
