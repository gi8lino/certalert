package ch.tkb.certalert.collector;

import ch.tkb.certalert.config.CertificateConfig.CertificateEntry;
import ch.tkb.certalert.model.CertificateInfo;
import ch.tkb.certalert.model.CertificateInfo.Status;
import ch.tkb.certalert.utils.CertificateLoader;
import ch.tkb.certalert.utils.KeystoreLoader;
import ch.tkb.certalert.utils.Resolver;
import java.io.File;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/** Reads one configured source, isolating failures to the affected file or alias. */
final class CertificateReader {
  private CertificateReader() {}

  /** Loads all aliases using a single validity check time. */
  static List<CertificateInfo> read(CertificateEntry entry, Instant now) {
    try {
      String type = entry.type().toLowerCase(Locale.ROOT);
      if (type.equals("tls")) {
        return describeChain(entry, "default", TlsCertificateReader.load(entry.path()), now);
      }
      if (type.equals("pem") || type.equals("crt")) {
        List<X509Certificate> certificates = CertificateLoader.loadAll(entry.path());
        return certificates.stream()
            .map(cert -> describe(entry, pemAlias(certificates.size(), cert), cert, now))
            .toList();
      }
      if (!KeystoreLoader.supports(type)) {
        throw new IllegalArgumentException("Unsupported certificate type: " + entry.type());
      }
      return readKeystore(entry, now);
    } catch (Exception error) {
      return List.of(failure(entry, "unknown", error));
    }
  }

  /** Keeps a failed alias from hiding the remaining certificates. */
  private static List<CertificateInfo> readKeystore(CertificateEntry entry, Instant now)
      throws Exception {
    String password = Resolver.resolve(entry.password());
    if (entry.password() != null && password == null) {
      throw new IllegalArgumentException("Configured password environment variable is missing");
    }

    KeyStore store = KeystoreLoader.load(entry.type(), entry.path(), password);
    List<CertificateInfo> results = new ArrayList<>();

    for (String alias : Collections.list(store.aliases())) {
      try {
        var chain = store.getCertificateChain(alias);
        if (chain == null || chain.length == 0) {
          results.add(describe(entry, alias, (X509Certificate) store.getCertificate(alias), now));
          continue;
        }
        results.addAll(describeChain(entry, alias, chain, now));
      } catch (Exception error) {
        results.add(failure(entry, alias, error));
      }
    }
    return results;
  }

  /** Includes source metadata even when the certificate cannot be read. */
  private static CertificateInfo.CertificateInfoBuilder source(
      CertificateEntry entry, String alias) {
    return CertificateInfo.builder()
        .name(entry.name())
        .type(entry.type())
        .path(entry.path())
        .fileName(new File(entry.path()).getName())
        .alias(alias);
  }

  /** Builds the result for a certificate or an alias without a certificate. */
  private static CertificateInfo describe(
      CertificateEntry entry, String alias, X509Certificate cert, Instant now) {
    return describe(entry, alias, cert, now, null, null);
  }

  /** Keeps the original leaf alias and exposes every supplied issuer separately. */
  static List<CertificateInfo> describeChain(
      CertificateEntry entry, String alias, java.security.cert.Certificate[] chain, Instant now) {
    List<CertificateInfo> results = new ArrayList<>();
    for (int i = 0; i < chain.length; i++) {
      String member = i == 0 ? alias : alias + "#chain-" + i;
      results.add(describe(entry, member, (X509Certificate) chain[i], now, i, chain.length));
    }
    return results;
  }

  private static CertificateInfo describe(
      CertificateEntry entry,
      String alias,
      X509Certificate cert,
      Instant now,
      Integer index,
      Integer length) {
    if (cert == null) {
      return source(entry, alias)
          .subject("certificate is missing")
          .status(Status.MISSING_CERTIFICATE)
          .build();
    }
    Instant start = cert.getNotBefore().toInstant();
    Instant end = cert.getNotAfter().toInstant();
    return source(entry, alias)
        .chainIndex(index)
        .chainLength(length)
        .metadata(metadata(cert))
        .subject(cert.getSubjectX500Principal().getName())
        .notBefore(start)
        .notAfter(end)
        .status(determineStatus(now, start, end))
        .build();
  }

  /** Records the load failure without retaining the exception in the snapshot. */
  private static CertificateInfo failure(CertificateEntry entry, String alias, Exception error) {
    String message = error.getMessage();
    if (message == null || message.isBlank()) {
      message = error.getClass().getSimpleName();
    }
    return source(entry, alias).subject(message).status(Status.LOAD_FAILED).build();
  }

  /** Uses the certificate fingerprint for stable aliases in bundles. */
  static String pemAlias(int certificateCount, X509Certificate certificate) {
    return certificateCount == 1 ? "default" : "sha256:" + certificateFingerprint(certificate);
  }

  private static ch.tkb.certalert.model.CertificateMetadata metadata(X509Certificate cert) {
    try {
      return ch.tkb.certalert.model.CertificateMetadata.from(cert, certificateFingerprint(cert));
    } catch (java.security.cert.CertificateParsingException e) {
      throw new IllegalArgumentException("Malformed certificate extensions", e);
    }
  }

  private static String certificateFingerprint(X509Certificate certificate) {
    try {
      byte[] encodedCertificate = certificate.getEncoded();
      byte[] fingerprintBytes = MessageDigest.getInstance("SHA-256").digest(encodedCertificate);
      return HexFormat.of().formatHex(fingerprintBytes);
    } catch (CertificateEncodingException | NoSuchAlgorithmException exception) {
      throw new IllegalStateException("Unable to calculate certificate fingerprint", exception);
    }
  }

  /** Checks the validity interval with an exclusive expiry boundary. */
  static Status determineStatus(Instant currentTime, Instant notBefore, Instant notAfter) {
    if (currentTime.isBefore(notBefore)) {
      return Status.NOT_YET_VALID;
    }
    return currentTime.isBefore(notAfter) ? Status.VALID : Status.EXPIRED;
  }
}
