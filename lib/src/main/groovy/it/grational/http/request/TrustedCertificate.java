package it.grational.http.request;

import java.security.GeneralSecurityException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Objects;
import javax.net.ssl.*;

/**
 * Trust exactly one server certificate, including outside its validity interval.
 * JSSE still checks the requested host. No trust store or global defaults change.
 */
public class TrustedCertificate {
	private final X509Certificate certificate;

	public TrustedCertificate(X509Certificate certificate) {
		this.certificate = Objects.requireNonNull(certificate, "Server certificate required");
	}

	void checkDeadline() throws SSLException {}

	// A fresh context prevents pooled connections and resumed sessions bypassing a new trust decision.
	final SSLContext context() throws SSLException {
		checkDeadline();
		try {
			SSLContext context = SSLContext.getInstance("TLS");
			context.init(null, new TrustManager[] {new ExactCertificate()}, null);
			return context;
		} catch (GeneralSecurityException ex) {
			throw new SSLException("Cannot create request-specific certificate trust", ex);
		}
	}

	private final class ExactCertificate implements X509TrustManager {
		@Override
		public X509Certificate[] getAcceptedIssuers() {
			return new X509Certificate[0];
		}

		@Override
		public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
			throw new CertificateException("Client authentication not supported");
		}

		@Override
		public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
			if (chain == null || chain.length == 0 || !certificate.equals(chain[0]))
				throw new CertificateException("Unexpected server certificate");
			try {
				checkDeadline();
			} catch (SSLException expired) {
				throw new CertificateException(expired);
			}
		}
	}
}
