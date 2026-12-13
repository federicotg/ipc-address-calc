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
package org.fede.calculator.chart;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.fede.calculator.money.series.MoneyAmountSeries;
import org.jfree.data.time.Day;
import org.jfree.data.time.TimeSeries;
import org.jfree.data.time.TimeTableXYDataset;

/**
 *
 * @author fede
 */
public class ChartSeriesMapper {

    private static final ConcurrentHashMap<YearMonth, Day> DAY_BY_MONTH = new ConcurrentHashMap<>();

    public static TimeSeries asTimeSeries(List<TimeSeriesDatapoint> series, String name) {
        final TimeSeries ts = new TimeSeries(name);
        final var seriesEndExclusive = seriesEndExclusive();
        for (var dp : series) {
            if (dp.ym().isBefore(seriesEndExclusive)) {
                ts.add(day(dp.ym()), dp.value());
            }
        }
        return ts;
    }

    public static TimeSeries asTimeSeries(MoneyAmountSeries series) {
        return asTimeSeries(series, seriesEndExclusive());
    }

    public static TimeSeries asTimeSeries(MoneyAmountSeries series, YearMonth seriesEndExclusive) {

        final TimeSeries ts = new TimeSeries(series.getName());
        series.forEach((ym, ma) -> {
            if (ym.isBefore(seriesEndExclusive)) {
                ts.add(day(ym), ma.amount());
            }
        });
        return ts;
    }

    public static TimeTableXYDataset asTimeTableXYDataset(List<MoneyAmountSeries> series) {
        var dataset = new TimeTableXYDataset();
        final var seriesEndExclusive = seriesEndExclusive();

        for (var s : series) {
            s.forEach((ym, ma) -> {
                if (ym.isBefore(seriesEndExclusive)) {
                    dataset.add(day(ym), ma.amount(), s.getName(), false);
                }
            });
        }

        return dataset;
    }

    /**
     * End-of-month Day for a YearMonth, cached for reuse across charts.
     */
    public static Day day(YearMonth ym) {
        return DAY_BY_MONTH.computeIfAbsent(
                ym,
                key -> new Day(key.lengthOfMonth(), key.getMonthValue(), key.getYear()));
    }

    /**
     * Day for an arbitrary date (e.g. purchase labels). Not cached by month.
     */
    public static Day day(LocalDate date) {
        return new Day(date.getDayOfMonth(), date.getMonthValue(), date.getYear());
    }

    private static YearMonth seriesEndExclusive() {
        // Include the current month: points with ym.isBefore(now + 1 month).
        return YearMonth.now().plusMonths(1);
    }

}
