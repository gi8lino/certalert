package ch.tkb.certalert.collector;

import ch.tkb.certalert.config.CertificateConfig;
import ch.tkb.certalert.config.CertificateConfig.CertificateEntry;
import ch.tkb.certalert.metrics.CertificateMetricsPublisher;
import ch.tkb.certalert.model.CertificateIdentity;
import ch.tkb.certalert.model.CertificateInfo;
import ch.tkb.certalert.model.CertificateInfo.Status;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Coordinates polling, change logging and publication of complete snapshots. */
@Component
public class CertificateCollector {
  private static final Logger log = LoggerFactory.getLogger(CertificateCollector.class);
  private final CertificateConfig config;
  private final CertificateMetricsPublisher metricsPublisher;
  private volatile Snapshot snapshot = new Snapshot(List.of(), null);

  /** Publishes results and their timestamp together for concurrent dashboard requests. */
  public record Snapshot(List<CertificateInfo> certificates, Instant updatedAt) {
    public Snapshot {
      certificates = List.copyOf(certificates);
    }
  }

  public CertificateCollector(
      CertificateConfig config, CertificateMetricsPublisher metricsPublisher) {
    this.config = config;
    this.metricsPublisher = metricsPublisher;
  }

  /** Returns the last completed poll, or an empty snapshot before the first poll. */
  public Snapshot snapshot() {
    return snapshot;
  }

  /** Serializes scheduled and manual polls while keeping snapshot reads lock-free. */
  @Scheduled(fixedDelayString = "${certalert.check-interval}")
  public synchronized void collectCertificateData() {
    Map<CertificateIdentity, CertificateInfo> previous = indexByIdentity(snapshot.certificates());
    long started = System.nanoTime();
    Instant now = Instant.now();
    List<CertificateInfo> results = new ArrayList<>();

    int replacements = 0;
    for (CertificateEntry entry : config.certificates()) {
      for (CertificateInfo info : CertificateReader.read(entry, now)) {
        var prior = previous.get(CertificateIdentity.from(info));
        if (replaced(prior, info)) replacements++;
        logChange(info, prior);
        results.add(info);
      }
    }

    Snapshot next = new Snapshot(results, Instant.now());
    snapshot = next;
    publishMetrics(next, started, replacements);
  }

  /** Suppresses repeated failures and distinguishes renewals from status changes. */
  private void logChange(CertificateInfo info, CertificateInfo previous) {
    if (replaced(previous, info)) {
      log.info(
          "Certificate replaced {}:{} SHA-256 {} → {}",
          info.getName(),
          info.getAlias(),
          previous.getMetadata().sha256Fingerprint(),
          info.getMetadata().sha256Fingerprint());
      return;
    }
    if (info.equals(previous)) {
      return;
    }
    if (info.getStatus() == Status.LOAD_FAILED) {
      log.warn(
          "Unable to load certificate {}:{}: {}",
          info.getName(),
          info.getAlias(),
          info.getSubject());
      return;
    }
    if (previous == null) {
      log.debug(
          "New certificate {}:{} status={} expires={}",
          info.getName(),
          info.getAlias(),
          info.getStatus(),
          expiry(info));
      return;
    }
    log.info(
        "Certificate {}:{} changed status={} → {} expiry={} → {}",
        info.getName(),
        info.getAlias(),
        previous.getStatus(),
        info.getStatus(),
        expiry(previous),
        expiry(info));
  }

  /** Compares readable certificates at the same source and alias. */
  static boolean replaced(CertificateInfo before, CertificateInfo after) {
    return before != null
        && before.getMetadata() != null
        && after.getMetadata() != null
        && !before
            .getMetadata()
            .sha256Fingerprint()
            .equals(after.getMetadata().sha256Fingerprint());
  }

  /** Uses the configured time zone for expiry timestamps in logs. */
  private String expiry(CertificateInfo info) {
    Instant end = info.getNotAfter();
    if (end == null) {
      return "unknown";
    }
    return java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
        end.atZone(config.dashboard().zoneId()));
  }

  /** Keeps the latest results available if metric registration fails. */
  private void publishMetrics(Snapshot next, long started, int replacements) {
    try {
      metricsPublisher.recordReplacements(replacements);
      metricsPublisher.publish(next.certificates());
      metricsPublisher.recordScan(
          next.certificates(), next.updatedAt(), System.nanoTime() - started);
    } catch (RuntimeException e) {
      log.warn("Failed to reconcile certificate metrics", e);
    }
  }

  /** Indexes the previous poll for change detection. */
  private Map<CertificateIdentity, CertificateInfo> indexByIdentity(List<CertificateInfo> infos) {
    Map<CertificateIdentity, CertificateInfo> index = new HashMap<>();
    for (CertificateInfo info : infos) {
      index.put(CertificateIdentity.from(info), info);
    }
    return index;
  }
}
