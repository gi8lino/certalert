package ch.tkb.certalert.utils;

import java.time.Duration;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Utility class for formatting durations between two points in time into human-readable strings.
 *
 * <p>Supports both short (e.g. "1y, 2mo, 5d") and long formats (e.g. "1 year, 2 months, 5 days"),
 * with comma-separated units.
 */
public final class TimeUtils {

  /** Prevents instantiation of this static utility class. */
  private TimeUtils() {}

  /**
   * Formats the difference between two Instants in short form. Returns null if either Instant is
   * null or end is before start.
   */
  public static String formatPeriod(Instant start, Instant end) {
    return formatPeriod(start, end, false);
  }

  /**
   * Formats the difference between two Instants.
   *
   * @param start the start Instant (may be null)
   * @param end the end Instant (may be null)
   * @param longFormat true for full unit names, false for abbreviated
   * @return formatted string or null if end is before start or any Instant is null
   */
  public static String formatPeriod(Instant start, Instant end, boolean longFormat) {
    return formatPeriod(start, end, longFormat, ZoneId.systemDefault());
  }

  /** Formats the difference between two instants using the supplied calendar time zone. */
  public static String formatPeriod(Instant start, Instant end, boolean longFormat, ZoneId zoneId) {
    if (start == null || end == null || end.isBefore(start)) {
      return null;
    }

    ZonedDateTime from = ZonedDateTime.ofInstant(start, zoneId);
    ZonedDateTime to = ZonedDateTime.ofInstant(end, zoneId);

    Period datePart = Period.between(from.toLocalDate(), to.toLocalDate());
    ZonedDateTime afterDate = from.plus(datePart);
    if (afterDate.isAfter(to)) {
      datePart = Period.between(from.toLocalDate(), to.toLocalDate().minusDays(1));
      afterDate = from.plus(datePart);
    }

    Duration timePart = Duration.between(afterDate, to);

    List<String> parts = new ArrayList<>();
    Unit.YEARS.append(parts, datePart.getYears(), longFormat);
    Unit.MONTHS.append(parts, datePart.getMonths(), longFormat);
    Unit.DAYS.append(parts, datePart.getDays(), longFormat);
    Unit.HOURS.append(parts, timePart.toHours(), longFormat);
    Unit.MINUTES.append(parts, timePart.toMinutesPart(), longFormat);

    return String.join(", ", parts);
  }

  /**
   * Formats a fixed interval in days, hours and minutes in short form. Returns null if duration is
   * null.
   */
  public static String formatDuration(Duration duration) {
    return formatDuration(duration, false);
  }

  /**
   * Formats a fixed interval in days, hours and minutes.
   *
   * @param duration the Duration to format (may be null)
   * @param longFormat true for full unit names, false for abbreviated units
   * @return formatted duration string or null if duration is null
   */
  public static String formatDuration(Duration duration, boolean longFormat) {
    if (duration == null || duration.isNegative()) {
      return null;
    }
    List<String> parts = new ArrayList<>();
    Unit.DAYS.append(parts, duration.toDays(), longFormat);
    Unit.HOURS.append(parts, duration.toHoursPart(), longFormat);
    Unit.MINUTES.append(parts, duration.toMinutesPart(), longFormat);
    return String.join(", ", parts);
  }

  /** Defines display labels for the date and time units included in a formatted period. */
  private enum Unit {
    /** Calendar year unit. */
    YEARS("y", " year", " years"),
    /** Calendar month unit. */
    MONTHS("mo", " month", " months"),
    /** Calendar day unit. */
    DAYS("d", " day", " days"),
    /** Elapsed hour unit. */
    HOURS("h", " hour", " hours"),
    /** Elapsed minute unit. */
    MINUTES("m", " minute", " minutes");

    /** Abbreviated label for the unit. */
    final String shortLabel;

    /** Singular long-form label for the unit. */
    final String singular;

    /** Plural long-form label for the unit. */
    final String plural;

    /** Keeps a zero-minute placeholder for periods shorter than a minute. */
    void append(List<String> parts, long quantity, boolean longFormat) {
      boolean showZero = this == MINUTES && parts.isEmpty();
      if (quantity == 0 && !showZero) {
        return;
      }
      String label = shortLabel;
      if (longFormat) {
        label = quantity == 1 ? singular : plural;
      }
      parts.add(quantity + label);
    }

    Unit(String shortLabel, String singular, String plural) {
      this.shortLabel = shortLabel;
      this.singular = singular;
      this.plural = plural;
    }
  }
}
