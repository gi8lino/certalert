package ch.tkb.certalert.metrics;

import ch.tkb.certalert.model.CertificateIdentity;
import ch.tkb.certalert.model.CertificateInfo;
import com.google.common.util.concurrent.AtomicDouble;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Publishes certificate metrics to the configured MeterRegistry. */
@Component
public class CertificateMetricsPublisher {

  private final Map<CertificateIdentity, MetricState> starts = new HashMap<>();
  private final Map<CertificateIdentity, MetricState> keySizes = new HashMap<>();
  private final Map<CertificateIdentity, MetricState> authorities = new HashMap<>();
  private final Map<CertificateIdentity, MetricState> selfSigned = new HashMap<>();
  private final AtomicDouble lastSuccess = new AtomicDouble();
  private final AtomicDouble lastScan = new AtomicDouble();
  private final AtomicDouble failures = new AtomicDouble();
  private final AtomicDouble duration = new AtomicDouble();

  /** Counts fingerprint changes across consecutive successful observations. */
  public void recordReplacements(int count) {
    meterRegistry.counter("certalert_certificate_replacements").increment(count);
  }

  private final MeterRegistry meterRegistry;

  /** Holds registered expiration metrics keyed by certificate identity. */
  private final Map<CertificateIdentity, MetricState> certExpirationMetrics = new HashMap<>();

  /** Holds registered remaining-days metrics keyed by certificate identity. */
  private final Map<CertificateIdentity, MetricState> certDaysRemainingMetrics = new HashMap<>();

  /** Holds registered validity metrics keyed by certificate identity. */
  private final Map<CertificateIdentity, MetricState> certValidityMetrics = new HashMap<>();

  /** Initializes the publisher with a MeterRegistry. */
  public CertificateMetricsPublisher(MeterRegistry meterRegistry) {
    this.meterRegistry = meterRegistry;
  }

  /** Reconciles registered metrics with the certificates observed during one collection cycle. */
  public void recordScan(
      Collection<CertificateInfo> certificates, Instant finished, long elapsedNanos) {
    long errors =
        certificates.stream()
            .filter(info ->
                switch (info.getStatus()) {
                  case LOAD_FAILED, MISSING_CERTIFICATE -> true;
                  default -> false;
                })
            .count();
    meterRegistry
        .gauge("certalert_collector_last_scan_seconds", lastScan)
        .set(finished.getEpochSecond());
    meterRegistry.gauge("certalert_collector_duration_seconds", duration).set(elapsedNanos / 1e9);
    meterRegistry.gauge("certalert_collector_errors", failures).set(errors);
    meterRegistry.gauge("certalert_collector_last_success_seconds", lastSuccess);
    if (errors == 0) lastSuccess.set(finished.getEpochSecond());
  }

  /** Reconciles certificate gauges with a complete snapshot. */
  public synchronized void publish(Collection<CertificateInfo> certificates) {
    Set<CertificateIdentity> active = new HashSet<>();
    Set<CertificateIdentity> expiring = new HashSet<>();
    Set<CertificateIdentity> knownStarts = new HashSet<>(),
        knownSizes = new HashSet<>(),
        details = new HashSet<>();
    Instant now = Instant.now();

    for (CertificateInfo info : certificates) {
      CertificateIdentity id = CertificateIdentity.from(info);
      active.add(id);
      if (info.getNotBefore() != null) {
        knownStarts.add(id);
        update(
            starts,
            id,
            "certalert_certificate_not_before_seconds",
            "Validity start in epoch seconds",
            info.getNotBefore().getEpochSecond());
      }
      var metadata = info.getMetadata();
      if (metadata != null) {
        details.add(id);
        update(
            authorities,
            id,
            "certalert_certificate_is_ca",
            "Certificate authority flag",
            metadata.certificateAuthority() ? 1 : 0);
        update(
            selfSigned,
            id,
            "certalert_certificate_self_signed",
            "Self-signed certificate flag",
            metadata.selfSigned() ? 1 : 0);
        if (metadata.publicKeyBits() != null) {
          knownSizes.add(id);
          update(
              keySizes,
              id,
              "certalert_certificate_public_key_bits",
              "Public key size in bits",
              metadata.publicKeyBits());
        }
      }
      double invalid = info.getStatus() == CertificateInfo.Status.VALID ? 0 : 1;
      update(
          certValidityMetrics,
          id,
          "certalert_certificate_validity",
          "Indicates if a certificate is valid (0 = valid, 1 = invalid)",
          invalid);

      if (info.getNotAfter() != null) {
        expiring.add(id);
        publishExpiration(id, info.getNotAfter(), now);
      }
    }

    removeInactive(starts, knownStarts);
    removeInactive(keySizes, knownSizes);
    removeInactive(authorities, details);
    removeInactive(selfSigned, details);
    removeInactive(certValidityMetrics, active);
    removeInactive(certExpirationMetrics, expiring);
    removeInactive(certDaysRemainingMetrics, expiring);
  }

  /** Both expiry gauges are derived from the same timestamp. */
  private void publishExpiration(CertificateIdentity id, Instant expiration, Instant now) {
    update(
        certExpirationMetrics,
        id,
        "certalert_certificate_expiration_seconds",
        "Certificate expiration time in epoch seconds",
        expiration.getEpochSecond());
    double days = Duration.between(now, expiration).toSeconds() / 86400.0;
    update(
        certDaysRemainingMetrics,
        id,
        "certalert_certificate_days_remaining",
        "Days until certificate expiration",
        days);
  }

  /** Registers each gauge once and updates its strongly referenced value on later polls. */
  private void update(
      Map<CertificateIdentity, MetricState> states,
      CertificateIdentity id,
      String name,
      String description,
      double value) {
    MetricState state = states.computeIfAbsent(id, key -> register(key, name, description, value));
    state.holder().set(value);
  }

  /** All certificate gauges use the same identity labels. */
  private MetricState register(
      CertificateIdentity id, String name, String description, double value) {
    AtomicDouble holder = new AtomicDouble(value);
    Gauge gauge =
        Gauge.builder(name, holder, AtomicDouble::get)
            .description(description)
            .tags(
                "certificate_name",
                id.name(),
                "alias",
                id.alias(),
                "path",
                id.path(),
                "type",
                id.type())
            .register(meterRegistry);
    return new MetricState(holder, gauge);
  }

  /** Removes gauges whose certificate identities are absent from the provided active set. */
  private void removeInactive(
      Map<CertificateIdentity, MetricState> metricStates, Set<CertificateIdentity> activeKeys) {
    metricStates
        .entrySet()
        .removeIf(entry -> {
          if (activeKeys.contains(entry.getKey())) {
            return false;
          }
          meterRegistry.remove(entry.getValue().gauge());
          return true;
        });
  }

  /** Holds the mutable value and registered gauge for one certificate metric. */
  private record MetricState(
      AtomicDouble holder, // Mutable value observed by the gauge.
      Meter gauge // Registered gauge that must be removed when stale.
      ) {}
}
