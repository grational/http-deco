package it.grational.http.request;

import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;
import javax.net.ssl.*;

/**
 * Only used for an explicit insecure request. The extended interface lets the
 * HTTP client delegate both certificate and endpoint checks to this context.
 */
final class InsecureTrust extends X509ExtendedTrustManager {
	private InsecureTrust() {}

	static SSLContext context() throws SSLException {
		try {
			SSLContext context = SSLContext.getInstance("TLS");
			context.init(null, new TrustManager[] {new InsecureTrust()}, null);
			return context;
		} catch (GeneralSecurityException ex) {
			throw new SSLException("Cannot create isolated TLS context", ex);
		}
	}

	@Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
	@Override public void checkClientTrusted(X509Certificate[] chain, String auth) {}
	@Override public void checkClientTrusted(X509Certificate[] chain, String auth, Socket socket) {}
	@Override public void checkClientTrusted(X509Certificate[] chain, String auth, SSLEngine engine) {}
	@Override public void checkServerTrusted(X509Certificate[] chain, String auth) {}
	@Override public void checkServerTrusted(X509Certificate[] chain, String auth, Socket socket) {}
	@Override public void checkServerTrusted(X509Certificate[] chain, String auth, SSLEngine engine) {}
}
