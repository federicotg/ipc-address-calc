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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Edits the text of an index series file ({@code [ { "year": 2026, "month": 11,
 * "value": 786.42 }, ... ]}) with narrow regular expressions instead of
 * re-serializing it, so the hand made formatting of the files is preserved.
 *
 * @author fede
 */
public final class IndexFileEditor {

    private static final Pattern LAST_VALUE = Pattern.compile("\"value\"\\s*:\\s*(?<value>-?\\d+(?:\\.\\d+)?)");

    private static final int DEFAULT_DECIMALS = 2;

    private IndexFileEditor() {
    }

    private static Pattern entryPattern(YearMonth ym) {
        return Pattern.compile(
                "(?<prefix>\\{\\s*\"year\"\\s*:\\s*" + ym.getYear()
                + "\\s*,\\s*\"month\"\\s*:\\s*" + ym.getMonthValue()
                + "\\s*,\\s*\"value\"\\s*:\\s*)(?<value>-?\\d+(?:\\.\\d+)?)(?<suffix>\\s*\\})");
    }

    /**
     * @return the text of the value currently stored for the month, if any.
     */
    public static Optional<String> findExistingValue(String text, YearMonth ym) {
        final var matcher = entryPattern(ym).matcher(text);
        return matcher.find() ? Optional.of(matcher.group("value")) : Optional.empty();
    }

    /**
     * Replaces only the number of the entry for the month. The entry must
     * exist.
     */
    public static String replaceValue(String text, YearMonth ym, String valueText) {
        final var matcher = entryPattern(ym).matcher(text);
        if (!matcher.find()) {
            throw new IllegalArgumentException("Could not update existing target month");
        }
        return text.substring(0, matcher.start("value")) + valueText + text.substring(matcher.end("value"));
    }

    /**
     * Adds an entry for the month just before the closing bracket.
     */
    public static String appendEntry(String text, YearMonth ym, String valueText) {
        final var insertAt = text.lastIndexOf(']');
        if (insertAt == -1) {
            throw new IllegalArgumentException("Target file does not look like a JSON array");
        }
        final var prefix = text.substring(0, insertAt).stripTrailing();
        final var suffix = text.substring(insertAt);
        final var comma = prefix.endsWith("}") ? "," : "";
        return "%s%s\n    { \"year\": %d, \"month\": %d, \"value\": %s}\n\n%s"
                .formatted(prefix, comma, ym.getYear(), ym.getMonthValue(), valueText, suffix);
    }

    public static int decimalPlaces(String valueText) {
        final var dot = valueText.indexOf('.');
        return dot < 0 ? 0 : valueText.length() - dot - 1;
    }

    /**
     * Decimals used by the last value of the file, 2 if there is none.
     */
    public static int decimalPlacesForAppend(String text) {
        final var matcher = LAST_VALUE.matcher(text);
        String last = null;
        while (matcher.find()) {
            last = matcher.group("value");
        }
        return last == null ? DEFAULT_DECIMALS : decimalPlaces(last);
    }

    public static String format(BigDecimal value, int decimals) {
        return value.setScale(decimals, RoundingMode.HALF_UP).toPlainString();
    }
}
