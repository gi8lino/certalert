package ch.tkb.certalert.utils;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TimeUtilsTest {
  @Test
  @DisplayName("formatPeriod returns null if start is null")
  void formatPeriod_nullStart() {
    Instant now = Instant.parse("2025-01-01T00:00:00Z");
    assertNull(TimeUtils.formatPeriod(null, now));
  }

  @Test
  @DisplayName("formatPeriod returns null if end is null")
  void formatPeriod_nullEnd() {
    Instant now = Instant.parse("2025-01-01T00:00:00Z");
    assertNull(TimeUtils.formatPeriod(now, null));
  }

  @Test
  @DisplayName("formatPeriod returns null if end is before start")
  void formatPeriod_endBeforeStart() {
    Instant start = Instant.parse("2025-01-02T00:00:00Z");
    Instant end = Instant.parse("2025-01-01T00:00:00Z");
    assertNull(TimeUtils.formatPeriod(start, end));
  }

  @Test
  @DisplayName("formatPeriod computes correct short format")
  void formatPeriod_short() {
    LocalDateTime start = LocalDateTime.of(2025, 1, 1, 0, 0);
    LocalDateTime end = start.plusYears(1).plusMonths(2).plusDays(3).plusHours(4).plusMinutes(5);

    Instant startInstant = start.atZone(ZoneId.of("UTC")).toInstant();
    Instant endInstant = end.atZone(ZoneId.of("UTC")).toInstant();

    String result = TimeUtils.formatPeriod(startInstant, endInstant, false, ZoneId.of("UTC"));
    assertEquals("1y, 2mo, 3d, 4h, 5m", result);
  }

  @Test
  @DisplayName("formatPeriod computes correct long format")
  void formatPeriod_long() {
    LocalDateTime start = LocalDateTime.of(2025, 1, 1, 0, 0);
    LocalDateTime end = start.plusYears(1).plusMonths(1).plusDays(1).plusHours(1).plusMinutes(1);

    Instant startInstant = start.atZone(ZoneId.of("UTC")).toInstant();
    Instant endInstant = end.atZone(ZoneId.of("UTC")).toInstant();

    String result = TimeUtils.formatPeriod(startInstant, endInstant, true, ZoneId.of("UTC"));
    assertEquals("1 year, 1 month, 1 day, 1 hour, 1 minute", result);
  }

  @Test
  @DisplayName("formatDuration returns null if duration is null")
  void formatDuration_null() {
    assertNull(TimeUtils.formatDuration((Duration) null));
  }

  @Test
  @DisplayName("formatDuration contains expected components")
  void formatDuration_components() {
    Duration dur = Duration.ofDays(2).plusHours(3).plusMinutes(15);
    String result = TimeUtils.formatDuration(dur);
    assertNotNull(result, "Result should not be null");
    assertTrue(result.contains("2d"), "Should contain '2d'");
    assertTrue(result.contains("3h"), "Should contain '3h'");
    assertTrue(result.contains("15m"), "Should contain '15m'");
  }

  @Test
  @DisplayName("formatPeriod borrows a day across midnight and a month boundary")
  void formatPeriod_overnightMonthBoundary() {
    Instant start = Instant.parse("2026-10-29T23:15:00Z");
    Instant end = Instant.parse("2026-11-01T02:30:00Z");
    assertEquals("2d, 3h, 15m", TimeUtils.formatPeriod(start, end, false, ZoneId.of("UTC")));
  }

  @Test
  @DisplayName("formatPeriod borrows a day across an overnight year boundary")
  void formatPeriod_overnightYearBoundary() {
    Instant start = Instant.parse("2026-12-31T23:15:00Z");
    Instant end = Instant.parse("2027-01-01T02:30:00Z");
    assertEquals("3h, 15m", TimeUtils.formatPeriod(start, end, false, ZoneId.of("UTC")));
  }

  @Test
  void accountsForRepeatedHourInZurich() {
    Instant start = Instant.parse("2025-10-26T00:30:00Z");
    assertEquals(
        "1h",
        TimeUtils.formatPeriod(start, start.plusSeconds(3600), false, ZoneId.of("Europe/Zurich")));
  }

  @Test
  void skipsMissingHourInZurich() {
    Instant start = Instant.parse("2025-03-30T00:30:00Z");
    assertEquals(
        "1h",
        TimeUtils.formatPeriod(start, start.plusSeconds(3600), false, ZoneId.of("Europe/Zurich")));
  }

  @Test
  void fixedIntervalsDoNotDependOnCalendarMonth() {
    assertEquals("31d", TimeUtils.formatDuration(Duration.ofDays(31)));
  }
}
