package ch.tkb.certalert.collector;

import static org.assertj.core.api.Assertions.assertThat;

import ch.tkb.certalert.config.CertificateConfig;
import ch.tkb.certalert.config.CertificateConfig.CertificateEntry;
import ch.tkb.certalert.metrics.CertificateMetricsPublisher;
import ch.tkb.certalert.model.CertificateInfo.Status;
import ch.tkb.certalert.utils.CertificateLoader;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class CertificateCollectorTest {
  @Test
  void acceptsOnlyExplicitTlsEndpoints() {
    var endpoint = TlsCertificateReader.endpoint("gateway.example:8443");
    assertThat(endpoint.getHost()).isEqualTo("gateway.example");
    assertThat(endpoint.getPort()).isEqualTo(8443);
    assertThat(TlsCertificateReader.endpoint("[::1]:443").getPort()).isEqualTo(443);
    assertThat(
            CertificateReader.read(
                    new CertificateEntry("test", "gateway.example:443/path", "tls", null),
                    Instant.now())
                .getFirst()
                .getStatus())
        .isEqualTo(Status.LOAD_FAILED);
  }

  @Test
  void observerNeverAcceptsAnUnverifiedChain() throws Exception {
    var chain =
        CertificateLoader.loadAll("tests/certs/pem/single.pem")
            .toArray(java.security.cert.X509Certificate[]::new);
    var observer = new TlsCertificateReader.ChainObserver();
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> observer.checkServerTrusted(chain, "RSA"))
        .isInstanceOf(java.security.cert.CertificateException.class)
        .hasMessage("Certificate observation complete");
  }

  @Test
  void detectsChangedFingerprintOnly() throws Exception {
    var certificates = CertificateLoader.loadAll("tests/certs/crt/multiple.crt");
    var entry = new CertificateEntry("test", "sample.jks", "jks", null);
    var before =
        CertificateReader.describeChain(
                entry,
                "gateway",
                new java.security.cert.Certificate[] {certificates.getFirst()},
                Instant.now())
            .getFirst();
    var after =
        CertificateReader.describeChain(
                entry,
                "gateway",
                new java.security.cert.Certificate[] {certificates.get(1)},
                Instant.now())
            .getFirst();
    assertThat(CertificateCollector.replaced(null, before)).isFalse();
    assertThat(CertificateCollector.replaced(before, before)).isFalse();
    assertThat(CertificateCollector.replaced(before, after)).isTrue();
  }

  @Test
  void failedScanPreservesLastSuccess() {
    var registry = new SimpleMeterRegistry();
    var publisher = new CertificateMetricsPublisher(registry);
    publisher.recordScan(List.of(), Instant.ofEpochSecond(10), 100);
    publisher.recordScan(
        CertificateReader.read(
            new CertificateEntry("missing", "missing.pem", "pem", null), Instant.now()),
        Instant.ofEpochSecond(20),
        200);
    assertThat(registry.get("certalert_collector_last_success_seconds").gauge().value())
        .isEqualTo(10);
    assertThat(registry.get("certalert_collector_errors").gauge().value()).isEqualTo(1);
  }

  @Test
  void retainsLeafAliasAndIndexesSuppliedIssuers() throws Exception {
    var chain =
        CertificateLoader.loadAll("tests/certs/crt/multiple.crt")
            .toArray(java.security.cert.Certificate[]::new);
    var results =
        CertificateReader.describeChain(
            new CertificateEntry("test", "sample.jks", "jks", null),
            "gateway",
            chain,
            Instant.now());
    assertThat(results).hasSize(chain.length);
    assertThat(results.getFirst().getAlias()).isEqualTo("gateway");
    assertThat(results.get(1).getAlias()).isEqualTo("gateway#chain-1");
    assertThat(results.get(1).getChainIndex()).isEqualTo(1);
    assertThat(results.get(1).getChainLength()).isEqualTo(chain.length);
  }

  @Test
  void removesMetadataMetricsOnFailure() {
    var registry = new SimpleMeterRegistry();
    var publisher = new CertificateMetricsPublisher(registry);
    publisher.publish(
        CertificateReader.read(
            new CertificateEntry("test", "tests/certs/pem/single.pem", "pem", null),
            Instant.now()));
    assertThat(registry.get("certalert_certificate_public_key_bits").gauge().value()).isPositive();
    publisher.publish(List.of());
    assertThat(registry.getMeters()).isEmpty();
  }

  @Test
  void exposesPublicMetadata() {
    var info =
        CertificateReader.read(
                new CertificateEntry("test", "tests/certs/pem/single.pem", "pem", null),
                Instant.now())
            .getFirst();
    assertThat(info.getMetadata().sha256Fingerprint()).matches("[0-9a-f]{64}");
    assertThat(info.getMetadata().issuer()).isNotBlank();
    assertThat(info.getMetadata().serialNumber()).isNotBlank();
  }

  @Test
  void marksCertificatesOutsideTheirValidityWindowAsInvalidOrExpired() {
    Instant notBefore = Instant.parse("2030-01-01T00:00:00Z");
    Instant notAfter = Instant.parse("2030-12-31T23:59:59Z");

    assertThat(CertificateReader.determineStatus(notBefore.minusSeconds(1), notBefore, notAfter))
        .isEqualTo(Status.NOT_YET_VALID);
    assertThat(CertificateReader.determineStatus(notBefore, notBefore, notAfter))
        .isEqualTo(Status.VALID);
    assertThat(CertificateReader.determineStatus(notAfter, notBefore, notAfter))
        .isEqualTo(Status.EXPIRED);
  }

  @Test
  void usesStableFingerprintsForCertificatesInPemBundles() throws Exception {
    var certificates = CertificateLoader.loadAll("tests/certs/crt/multiple.crt");

    String firstAlias = CertificateReader.pemAlias(certificates.size(), certificates.getFirst());
    String secondAlias = CertificateReader.pemAlias(certificates.size(), certificates.get(1));

    assertThat(firstAlias).matches("sha256:[0-9a-f]{64}");
    assertThat(secondAlias).matches("sha256:[0-9a-f]{64}");
    assertThat(firstAlias).isNotEqualTo(secondAlias);
  }

  @Test
  void isolatesMissingPasswordAndPreservesSourceMetadata() {
    var missing =
        new CertificateEntry(
            "missing",
            "tests/certs/jks/regular.jks",
            "jks",
            "env:CERTALERT_TEST_ENV_VALUE_THAT_SHOULD_NOT_EXIST");
    var pem = new CertificateEntry("working", "tests/certs/pem/single.pem", "pem", null);
    var config = new CertificateConfig(null, List.of(missing, pem), null);
    var collector =
        new CertificateCollector(
            config, new CertificateMetricsPublisher(new SimpleMeterRegistry()));
    var initial = collector.snapshot();

    collector.collectCertificateData();

    var snapshot = collector.snapshot();
    assertThat(initial.certificates()).isEmpty();
    assertThat(initial.updatedAt()).isNull();
    assertThat(snapshot.updatedAt()).isNotNull();
    assertThat(snapshot.certificates()).hasSize(2);
    var failure = snapshot.certificates().getFirst();
    assertThat(failure.getStatus()).isEqualTo(Status.LOAD_FAILED);
    assertThat(failure.getFileName()).isEqualTo("regular.jks");
    assertThat(failure.getSubject()).contains("environment variable");
    assertThat(snapshot.certificates().getLast().getNotAfter()).isNotNull();
  }
}
