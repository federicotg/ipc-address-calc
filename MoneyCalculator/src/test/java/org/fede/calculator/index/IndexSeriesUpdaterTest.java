package org.fede.calculator.index;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class IndexSeriesUpdaterTest {

    private static final String ORIGINAL = """
            [
                { "year": 2026, "month": 10, "value": 820.17},
                { "year": 2026, "month": 11, "value": 786.42}
            ]
            """;

    @TempDir
    Path repo;

    private Path file;
    private IndexSeriesUpdater updater;

    @BeforeEach
    void setUp() throws IOException {
        Files.createDirectories(repo.resolve("index"));
        file = repo.resolve(IndexSeries.CSPX_USD.relativePath());
        Files.writeString(file, ORIGINAL);
        // Never used: every test passes a manual value, so no request is sent.
        updater = new IndexSeriesUpdater(repo, Map.of(), HttpClient.newHttpClient());
    }

    @Test
    void updatesCurrentMonthKeepingDecimals() throws Exception {
        final var result = updater.update(IndexSeries.CSPX_USD, LocalDate.of(2026, 11, 28),
                Optional.of(new BigDecimal("790.126")), false);

        assertEquals(IndexSeriesUpdater.Action.UPDATED, result.action());
        assertEquals(Optional.of("786.42"), result.oldValue());
        assertEquals("790.13", result.newValue());
        assertEquals(ORIGINAL.replace("786.42", "790.13"), Files.readString(file));
    }

    @Test
    void appendsMissingMonth() throws Exception {
        final var result = updater.update(IndexSeries.CSPX_USD, LocalDate.of(2026, 12, 1),
                Optional.of(new BigDecimal("800")), false);

        assertEquals(IndexSeriesUpdater.Action.APPENDED, result.action());
        assertTrue(Files.readString(file).contains("{ \"year\": 2026, \"month\": 12, \"value\": 800.00}"));
    }

    @Test
    void dryRunDoesNotWrite() throws Exception {
        final var result = updater.update(IndexSeries.CSPX_USD, LocalDate.of(2026, 11, 28),
                Optional.of(new BigDecimal("1")), true);

        assertEquals(false, result.written());
        assertEquals(ORIGINAL, Files.readString(file));
    }

    @Test
    void rejectsMissingFileAndUnknownSeries() {
        assertThrows(IOException.class,
                () -> updater.update(IndexSeries.EIMI_USD, LocalDate.now(), Optional.of(BigDecimal.ONE), false));
        assertThrows(IllegalArgumentException.class,
                () -> IndexSeries.fromSeriesName("../x"));
        assertThrows(IllegalArgumentException.class,
                () -> IndexSeries.fromSeriesName("NOPE"));
    }

    @Test
    void failsWithoutConfiguredSource() {
        assertThrows(IllegalArgumentException.class,
                () -> updater.update(IndexSeries.CSPX_USD, LocalDate.now(), Optional.empty(), false));
    }
}
