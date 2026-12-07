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

/**
 *
 * @author fede
 */
public enum IncomeSeries {

    LIFIA("lifia", "LIFIA", true),
    UNLP("unlp", "UNLP", true),
    DESPEGAR("despegar", "Despegar ARS", true),
    DESPEGAR_SPLIT("despegar-split", "Despegar USD", true),
    OTHER_ARS("other-ars", "Other ARS", false),
    OTHER_USD("other-usd", "Other USD", false),
    OTHER_EUR("other-eur", "Other €", false);

    private final String seriesName;
    private final String displayName;
    private final boolean regular;

    IncomeSeries(String seriesName, String displayName, boolean regular) {
        this.seriesName = seriesName;
        this.displayName = displayName;
        this.regular = regular;
    }

    public String getSeriesName() {
        return seriesName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDescription() {
        return displayName;
    }

    /**
     * Path relative to the app-resources root, e.g. {@code income/lifia.json}.
     */
    public String getResourceName() {
        return "income/" + seriesName + ".json";
    }

    public boolean isRegular() {
        return regular;
    }

}
