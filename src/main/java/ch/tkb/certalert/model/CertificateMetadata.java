package ch.tkb.certalert.model;

import java.security.PublicKey;
import java.security.cert.CertificateParsingException;
import java.security.cert.X509Certificate;
import java.security.interfaces.*;
import java.util.ArrayList;
import java.util.List;

/** Public X.509 inventory fields, independent of certificate validity. */
public record CertificateMetadata(
    String issuer,
    String serialNumber,
    String sha256Fingerprint,
    String signatureAlgorithm,
    String publicKeyAlgorithm,
    Integer publicKeyBits,
    boolean certificateAuthority,
    boolean selfSigned,
    List<String> alternativeNames,
    List<String> keyUsage,
    List<String> extendedKeyUsage) {
  private static final List<String> USAGES =
      List.of(
          "digitalSignature",
          "contentCommitment",
          "keyEncipherment",
          "dataEncipherment",
          "keyAgreement",
          "keyCertSign",
          "cRLSign",
          "encipherOnly",
          "decipherOnly");

  /** Extracts public fields without accessing private key material. */
  public static CertificateMetadata from(X509Certificate cert, String fingerprint)
      throws CertificateParsingException {
    var key = cert.getPublicKey();
    var names = new ArrayList<String>();
    var sans = cert.getSubjectAlternativeNames();
    if (sans != null)
      for (var san : sans) {
        if (san.get(1) instanceof String value) names.add(value);
      }
    var usage = new ArrayList<String>();
    boolean[] bits = cert.getKeyUsage();
    if (bits != null)
      for (int i = 0; i < Math.min(bits.length, USAGES.size()); i++) {
        if (bits[i]) usage.add(USAGES.get(i));
      }
    var extended = cert.getExtendedKeyUsage();
    return new CertificateMetadata(
        cert.getIssuerX500Principal().getName(),
        cert.getSerialNumber().toString(16),
        fingerprint,
        cert.getSigAlgName(),
        key.getAlgorithm(),
        size(key),
        cert.getBasicConstraints() >= 0,
        selfSigned(cert),
        List.copyOf(names),
        List.copyOf(usage),
        extended == null ? List.of() : List.copyOf(extended));
  }

  /** Returns the modulus or field size when the key exposes it. */
  private static Integer size(PublicKey key) {
    if (key instanceof RSAKey rsa) return rsa.getModulus().bitLength();
    if (key instanceof ECKey ec) return ec.getParams().getCurve().getField().getFieldSize();
    if (key instanceof DSAKey dsa && dsa.getParams() != null)
      return dsa.getParams().getP().bitLength();
    return null;
  }

  /** Verifies the signature for self-issued certificates. */
  private static boolean selfSigned(X509Certificate cert) {
    if (!cert.getIssuerX500Principal().equals(cert.getSubjectX500Principal())) return false;
    try {
      cert.verify(cert.getPublicKey());
      return true;
    } catch (java.security.GeneralSecurityException e) {
      return false;
    }
  }
}
