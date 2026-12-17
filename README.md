# CertAlert

[![tag](https://img.shields.io/github/tag/gi8lino/certalert.svg?style=flat-square)](https://github.com/gi8lino/certalert/releases/latest)
![tests](https://github.com/gi8lino/certalert/actions/workflows/tests.yml/badge.svg)
[![build](https://github.com/gi8lino/certalert/actions/workflows/release.yml/badge.svg)](https://github.com/gi8lino/certalert/actions/workflows/release.yml)
[![license](https://img.shields.io/github/license/gi8lino/certalert.svg?style=flat-square)](LICENSE)

CertAlert is a lightweight X.509 inventory and monitoring exporter for files, Java keystores and optional remote TLS endpoints. It provides a dashboard at `/` and Prometheus metrics at `/metrics`.

![CertAlert dashboard](docs/dashboard.png)

## Quick start

Create `certalert.yaml`:

```yaml
certalert:
  check-interval: 2m
  dashboard:
    warning-threshold: 20d
    critical-threshold: 3d
    zone-id: UTC
  certificates:
    - name: example
      path: /certs/example.pem
      type: pem
```

Run the container with the configuration and certificate files mounted read-only:

```bash
docker run --rm -p 8080:8080 \
  -v "$PWD/certalert.yaml:/config/certalert.yaml:ro" \
  -v "$PWD/certs:/certs:ro" \
  ghcr.io/gi8lino/certalert:latest
```

Open `http://localhost:8080` for the dashboard or scrape `http://localhost:8080/metrics` with Prometheus.

For Kubernetes, adapt the example files in `deploy/kubernetes` with your image, certificates, and secrets, then apply them:

```bash
kubectl apply -f deploy/kubernetes/
```

### Kubernetes certificate mounts

The configured certificate path must be the path **inside the container** and match the volume mount:

**certalert.yaml**

```yaml
certalert:
  certificates:
    - name: gateway
      path: /certs/gateway.p12
      type: pkcs12
```

Mount ConfigMaps and Secrets as complete directories, not with `subPath`. CertAlert reopens certificate files on every poll, so Kubernetes-projected file updates are used on the next scan after Kubernetes propagates them. Changes to `certalert.yaml` still require a Pod restart because application configuration is loaded at startup.

Supported source types are `pem`, `crt`, `jks`, `jceks`, `pkcs12`, `p12`, `dks`, and `pkcs11`.

## Password files

For keystores, use a Kubernetes Secret mounted at `/passwords` and refer to its in-container file path. The `//` separates the file path from the key to read:

```yaml
certalert:
  certificates:
    - name: gateway
      path: /certs/gateway.p12
      type: pkcs12
      password: file:/passwords/certificates.passwords//gateway_password
```

The mounted `certificates.passwords` file uses `key = value` lines:

```text
gateway_password = replace-me
```

Password-file updates are used on the next poll after Kubernetes projects the updated Secret. Other supported sources are `env:`, `json:`, `yaml:`, `ini:`, `properties:`, and `toml:`.

If a configured `env:` variable is missing or a TOML file contains syntax errors, Certalert reports `LOAD_FAILED` for that keystore. Omit `password` for a keystore that requires no password.

For structured password files, use a dot-separated key path after `//`:

```yaml
# passwords.yaml
gateway:
  password: replace-me
```

`yaml:/passwords/passwords.yaml//gateway.password`

```toml
# passwords.toml
[gateway]
password = "replace-me"
```

`toml:/passwords/passwords.toml//gateway.password`

```properties
# passwords.properties
gateway.password=replace-me
```

`properties:/passwords/passwords.properties//gateway.password`

## Certificate states and alerts

CertAlert builds a new certificate snapshot on every polling interval.

- An expired but readable certificate remains `EXPIRED`, has validity metric value `1`, and remains visible in the dashboard.
- A renewed certificate updates its expiry and remaining-days metrics on the next scan.
- A removed configuration entry has its metrics removed on the next scan. Prometheus alerts based on those metrics resolve after the next scrape and rule evaluation; resolved notifications depend on Alertmanager receiver settings.
- A certificate can be `EXPIRED`, `NOT_YET_VALID`, `MISSING_CERTIFICATE`, or `LOAD_FAILED`; the latter three use the dashboard error state.

The example [PrometheusRule](deploy/kubernetes/prometheus-rules.example.yaml) contains warning, urgent-expiry, expired, and invalid-certificate alerts.

## Remote TLS endpoints

Add an entry under `certalert.certificates` to observe the chain presented by a direct TLS listener.

```yaml
- name: gateway
  type: tls
  path: gateway.example.org:443
```

Use a DNS name for SNI or a bracketed IPv6 address with an explicit port. Only configure endpoints you intend to contact. Each scan opens a fresh connection with five-second connect and read timeouts and stops at certificate verification. The peer may log an aborted handshake. This records even expired and self-signed certificates without sending application data, checking hostname or establishing trust. STARTTLS is unsupported.

## Certificate inventory

`GET /api/certificates` returns the latest snapshot. Each readable certificate includes `metadata` with issuer, hexadecimal serial number, SHA-256 fingerprint, signature and key algorithms, key size where known, CA and self-signed flags, textual SANs, key usage and extended usage OIDs. Validity describes the time window only.

Keystore key entries expose each supplied chain member separately. The leaf keeps its alias and issuers use the reserved suffix `#chain-N` starting at 1. The API reports zero-based `chainIndex` and `chainLength`. PEM bundles remain unordered inventory entries because files can contain unrelated certificates.

## Metrics

- `certalert_certificate_expiration_seconds`: certificate expiry as a Unix timestamp.
- `certalert_certificate_days_remaining`: days until expiry.
- `certalert_certificate_validity`: `0` for valid and `1` for invalid or expired.

- `certalert_certificate_not_before_seconds` gives the validity start timestamp.
- `certalert_certificate_public_key_bits` gives the key size when available.
- `certalert_certificate_is_ca` and `certalert_certificate_self_signed` are boolean gauges (1 means true).

These certificate metrics use the labels `certificate_name`, `alias`, `path`, and `type`.

Unlabelled collector gauges report the latest completed scan (`certalert_collector_last_scan_seconds`), duration (`certalert_collector_duration_seconds`), unreadable or missing entries (`certalert_collector_errors`) and most recent error-free scan (`certalert_collector_last_success_seconds`, initially zero). Expired certificates still count as readable.

When the same source and alias have different SHA-256 fingerprints on consecutive scans, CertAlert logs the change and increments `certalert_certificate_replacements_total`. Restarting or recovering from a failed read establishes a fresh baseline. Fingerprint-based PEM bundle aliases appear as removals and additions.

## Contributing

Contributions are welcome. See [CONTRIBUTING.md](.github/CONTRIBUTING.md).

## License

Licensed under the [MIT License](LICENSE).
