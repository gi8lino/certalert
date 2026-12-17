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
  public synchronized void publish(Collection<CertificateInfo> certificates) {
    Set<CertificateIdentity> active = new HashSet<>();
    Set<CertificateIdentity> expiring = new HashSet<>();
    Instant now = Instant.now();

    for (CertificateInfo info : certificates) {
      CertificateIdentity id = CertificateIdentity.from(info);
      active.add(id);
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
