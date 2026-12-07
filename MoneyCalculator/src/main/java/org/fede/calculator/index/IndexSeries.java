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
package org.fede.calculator.index;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.fede.calculator.money.Currency;

/**
 * Catalog of index JSON series under {@code index/}. Fetch URLs stay in
 * {@code sources.json}; this enum holds stable domain identity and metadata.
 *
 * @author fede
 */
public enum IndexSeries {

    AY24_USD("AY24-USD", "AY24", Kind.ASSET_PRICE, Currency.USD, Currency.AY24),
    CAPLUSA_AR_PESO("CAPLUSA_AR-peso", "CAPLUSA", Kind.ASSET_PRICE, Currency.ARS, Currency.CAPLUSA),
    CONAAFA_AR_PESO("CONAAFA_AR-peso", "CONAAFA", Kind.ASSET_PRICE, Currency.ARS, Currency.CONAAFA),
    CONBALA_AR_PESO("CONBALA_AR-peso", "CONBALA", Kind.ASSET_PRICE, Currency.ARS, Currency.CONBALA),
    CSPX_USD("CSPX-USD", "CSPX", Kind.ASSET_PRICE, Currency.USD, Currency.CSPX),
    EIMI_USD("EIMI-USD", "EIMI", Kind.ASSET_PRICE, Currency.USD, Currency.EIMI),
    IWDA_USD("IWDA-USD", "IWDA", Kind.ASSET_PRICE, Currency.USD, Currency.IWDA),
    MEUD_EUR("MEUD-EUR", "MEUD", Kind.ASSET_PRICE, Currency.EUR, Currency.MEUD),
    RTWO_USD("RTWO-USD", "RTWO", Kind.ASSET_PRICE, Currency.USD, Currency.RTWO),
    XRSU_USD("XRSU-USD", "XRSU", Kind.ASSET_PRICE, Currency.USD, Currency.XRSU),
    XUSE_USD("XUSE-USD", "XUSE", Kind.ASSET_PRICE, Currency.USD, Currency.XUSE),
    UVA_PESO("UVA-peso", "UVA", Kind.ASSET_PRICE, Currency.ARS, Currency.UVA),

    USD_DAI("USD-DAI", "USD/DAI", Kind.FX, Currency.USD, Currency.DAI),
    USD_EUR("USD-EUR", "USD/EUR", Kind.FX, Currency.USD, Currency.EUR),
    PESO_DOLAR_LIBRE("peso-dolar-libre", "Dólar MEP", Kind.FX, Currency.ARS, Currency.USD),

    BLS("bls", "US CPI", Kind.INFLATION, Currency.USD, null),

    SEEN_PRICES("seen-prices", "Seen prices", Kind.OTHER, Currency.USD, null);

    public enum Kind {
        ASSET_PRICE,
        FX,
        INFLATION,
        OTHER
    }

    private static final Map<String, IndexSeries> BY_SERIES_NAME = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(IndexSeries::getSeriesName, Function.identity()));

    private final String seriesName;
    private final String displayName;
    private final Kind kind;
    private final Currency unit;
    private final Currency related;

    IndexSeries(String seriesName, String displayName, Kind kind, Currency unit, Currency related) {
        this.seriesName = seriesName;
        this.displayName = displayName;
        this.kind = kind;
        this.unit = unit;
        this.related = related;
    }

    public String getSeriesName() {
        return seriesName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public Kind getKind() {
        return kind;
    }

    public Currency getUnit() {
        return unit;
    }

    /**
     * Asset being priced, or FX counterparty; {@code null} when not applicable.
     */
    public Currency getRelated() {
        return related;
    }

    /**
     * Path relative to the app-resources root, e.g. {@code index/CSPX-USD.json}.
     */
    public Path relativePath() {
        return Path.of("index", seriesName + ".json");
    }

    /**
     * Resource name as consumed by {@code SeriesReader}, always with
     * {@code /}.
     */
    public String getResourceName() {
        return "index/" + seriesName + ".json";
    }

    public static IndexSeries fromSeriesName(String seriesName) {
        final var series = BY_SERIES_NAME.get(seriesName);
        if (series == null) {
            throw new IllegalArgumentException("Unknown index series: " + seriesName);
        }
        return series;
    }
}
