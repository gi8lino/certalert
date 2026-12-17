package ch.tkb.certalert.web;

import ch.tkb.certalert.config.CertificateConfig;
import ch.tkb.certalert.model.CertificateInfo;
import ch.tkb.certalert.model.CertificateMetadata;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/** Renders the real dashboard offline with a stable, public example inventory. */
public final class DashboardExample {
  private static final Instant NOW = Instant.parse("2026-12-17T12:00:00Z");

  private DashboardExample() {}

  /** Writes a standalone HTML page for the screenshot target. */
  public static void main(String[] args) throws IOException {
    var resolver = new ClassLoaderTemplateResolver();
    resolver.setPrefix("templates/");
    resolver.setSuffix(".html");
    resolver.setCharacterEncoding("UTF-8");
    var engine = new SpringTemplateEngine();
    engine.setTemplateResolver(resolver);

    var config =
        new CertificateConfig(
            null, List.of(), new CertificateConfig.Dashboard(null, null, "yyyy-MM-dd HH:mm", null));
    var controller = new DashboardController(null, config, "dev");
    var context = new Context();
    context.setVariable("appVersion", "dev");
    context.setVariable("lastUpdate", "2026-12-17 12:00");
    context.setVariable("checkInterval", "10m");
    context.setVariable(
        "certificates",
        List.of(
                certificate("API gateway", "api", "tls", 72),
                certificate("Billing", "billing", "pem", 12),
                certificate("Customer portal", "portal", "pkcs12", 2),
                certificate("Identity", "login", "jks", 146),
                certificate("Internal registry", "registry", "tls", 28),
                certificate("Legacy service", "legacy", "crt", -5),
                certificate("Mail relay", "mail", "pem", 18),
                certificate("Monitoring", "metrics", "jks", 90),
                certificate("Web frontend", "www", "tls", 64))
            .stream()
            .map(info -> controller.toView(info, NOW))
            .toList());

    Path output = Path.of(args[0]);
    Files.createDirectories(output.getParent());
    Files.writeString(output, engine.process("dashboard", context));
  }

  /** Builds a sample row whose validity and display thresholds use the same reference date. */
  private static CertificateInfo certificate(String name, String host, String type, int days) {
    String domain = host + ".example.org";
    String file = type.equals("tls") ? domain + ":443" : host + "." + type;
    var expiry = NOW.plus(days, ChronoUnit.DAYS);
    return CertificateInfo.builder()
        .name(name)
        .type(type)
        .fileName(file)
        .path(file)
        .alias(type.equals("jks") || type.equals("pkcs12") ? host : "default")
        .subject("CN=" + domain)
        .metadata(
            new CertificateMetadata(
                "CN=Example CA",
                "01",
                "00".repeat(32),
                "SHA256withRSA",
                "RSA",
                2048,
                false,
                false,
                List.of(domain),
                List.of("digitalSignature"),
                List.of("1.3.6.1.5.5.7.3.1")))
        .notBefore(expiry.minus(365, ChronoUnit.DAYS))
        .notAfter(expiry)
        .status(days < 0 ? CertificateInfo.Status.EXPIRED : CertificateInfo.Status.VALID)
        .build();
  }
}
