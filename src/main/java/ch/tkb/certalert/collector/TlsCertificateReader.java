package ch.tkb.certalert.collector;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import javax.net.ssl.*;

/** Observes the presented chain without authenticating or sending application data. */
final class TlsCertificateReader {
  private static final int TIMEOUT_MILLIS = 5000;

  private TlsCertificateReader() {}

  /** Accepts only a host and explicit port from operator configuration. */
  static URI endpoint(String address) {
    URI uri = URI.create("tls://" + address);
    if (uri.getHost() == null
        || uri.getPort() < 1
        || uri.getPort() > 65535
        || uri.getUserInfo() != null
        || !uri.getPath().isEmpty()
        || uri.getQuery() != null
        || uri.getFragment() != null) {
      throw new IllegalArgumentException("Expected TLS host:port");
    }
    return uri;
  }

  /** Uses a fresh context per scan to avoid resuming sessions after rotation. */
  static X509Certificate[] load(String address) throws Exception {
    var uri = endpoint(address);
    var observer = new ChainObserver();
    SSLContext context = SSLContext.getInstance("TLS");
    context.init(new KeyManager[0], new TrustManager[] {observer}, null);
    try (Socket transport = new Socket()) {
      transport.connect(new InetSocketAddress(uri.getHost(), uri.getPort()), TIMEOUT_MILLIS);
      try (SSLSocket socket =
          (SSLSocket)
              context
                  .getSocketFactory()
                  .createSocket(transport, uri.getHost(), uri.getPort(), true)) {
        socket.setSoTimeout(TIMEOUT_MILLIS);
        try {
          socket.startHandshake();
        } catch (SSLHandshakeException error) {
          if (observer.chain == null) throw error;
          return observer.chain;
        }
        throw new SSLHandshakeException("No server certificate received");
      }
    }
  }

  /** Stops the handshake at the trust check, including for expired and private certificates. */
  static final class ChainObserver implements X509TrustManager {
    private X509Certificate[] chain;

    @Override
    public void checkServerTrusted(X509Certificate[] presented, String authType)
        throws CertificateException {
      if (presented == null || presented.length == 0)
        throw new CertificateException("Missing peer chain");
      chain = presented.clone();
      throw new CertificateException("Certificate observation complete");
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType)
        throws CertificateException {
      throw new CertificateException("Client authentication unsupported");
    }

    @Override
    public X509Certificate[] getAcceptedIssuers() {
      return new X509Certificate[0];
    }
  }
}
