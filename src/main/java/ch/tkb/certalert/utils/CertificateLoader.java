package ch.tkb.certalert.utils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Utility class for loading X.509 certificates from PEM or CRT files.
 *
 * <p>Supports both single certificates and PEM bundles containing multiple certificates (e.g., full
 * certificate chains).
 */
public final class CertificateLoader {

  /** Prevents instantiation of this static utility class. */
  private CertificateLoader() {}

  /**
   * Loads all X.509 certificates from the given file path.
   *
   * @param path the absolute or relative path to a PEM or CRT file
   * @return a list of {@link X509Certificate} objects; never null
   * @throws IOException if the file is missing or unreadable
   * @throws CertificateException if the content cannot be parsed as X.509 certificates
   */
  public static List<X509Certificate> loadAll(String path)
      throws IOException, CertificateException {
    Path normalized = Paths.get(path).toAbsolutePath().normalize();

    if (!Files.isRegularFile(normalized)) {
      throw new IllegalArgumentException("Certificate file does not exist: " + normalized);
    }

    try (InputStream in = Files.newInputStream(normalized)) {
      CertificateFactory factory = CertificateFactory.getInstance("X.509");
      Collection<? extends Certificate> certs = factory.generateCertificates(in);

      List<X509Certificate> result = new ArrayList<>();
      for (Certificate cert : certs) {
        result.add((X509Certificate) cert);
      }

      if (result.isEmpty()) {
        throw new IllegalArgumentException("No certificates found in file: " + normalized);
      }

      return result;
    }
  }
}
