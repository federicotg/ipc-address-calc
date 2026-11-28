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

/**
 * Where to fetch a quote from, and how to read the price out of the response.
 *
 * @author fede
 */
public sealed interface QuoteSource {

    String url();

    /**
     * Yahoo Finance chart endpoint. If {@code currency} is not null the quote
     * currency reported by Yahoo must match.
     */
    record YahooChart(String url, String currency) implements QuoteSource {

    }

    /**
     * London Stock Exchange {@code alldata} endpoint.
     */
    record LseAllData(String url) implements QuoteSource {

    }

    /**
     * Any JSON API, price located by a dot separated path such as
     * {@code $.mep.al30.ci.price}.
     */
    record JsonPath(String url, String path) implements QuoteSource {

        public JsonPath {
            if (path == null) {
                throw new IllegalArgumentException("json_path source must include path");
            }
        }
    }

    /**
     * Raw shape of an entry in {@code sources.json}.
     */
    record Config(String provider, String url, String currency, String path) {

        public QuoteSource toSource() {
            if (this.provider == null || this.url == null) {
                throw new IllegalArgumentException("Source must include provider and url");
            }
            return switch (this.provider) {
                case "yahoo_chart" ->
                    new YahooChart(this.url, this.currency);
                case "lse_alldata" ->
                    new LseAllData(this.url);
                case "json_path" ->
                    new JsonPath(this.url, this.path);
                default ->
                    throw new IllegalArgumentException("Unsupported provider: " + this.provider);
            };
        }
    }
}
