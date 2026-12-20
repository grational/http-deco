package it.grational.http.request

import it.grational.http.response.Response
import it.grational.http.response.HttpResponse
import it.grational.proxy.BasicProxyAuthentication
import it.grational.proxy.ProxyAuthentication
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSession
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import java.security.cert.X509Certificate
import java.security.SecureRandom

/** The default transport on all supported Java versions. */
final class UrlConnectionTransport implements Transport {
	@Override
	HttpResponse send(PreparedRequest request) {
		byte[] content = request.body()
		Map parameters = request.options()
		HttpURLConnection connection = openConnection(request, content != null)
		if (parameters.trust != null) {
			HttpsURLConnection secure = (HttpsURLConnection) connection
			secure.setSSLSocketFactory(parameters.trust.context().socketFactory)
			secure.instanceFollowRedirects = false
		}
		if (parameters.insecure && connection instanceof HttpsURLConnection)
			insecure(connection)
		connection.requestMethod = request.method()
		if (parameters.connectTimeout)
			connection.connectTimeout = parameters.connectTimeout
		if (parameters.readTimeout)
			connection.readTimeout = parameters.readTimeout
		if (parameters.containsKey('allowUserInteraction'))
			connection.allowUserInteraction = parameters.allowUserInteraction
		if (parameters.containsKey('useCaches'))
			connection.useCaches = parameters.useCaches
		if (!parameters.trust && parameters.containsKey('followRedirects'))
			connection.instanceFollowRedirects = parameters.followRedirects

		request.headers().each { key, value -> connection.setRequestProperty(key, value) }

		if (content != null) {
			// A buffered POST can be replayed by Java after a lost response.
			connection.doOutput = true
			connection.setFixedLengthStreamingMode((long) content.length)
			connection.instanceFollowRedirects = false
		}

		try {
			connection.connect()
		} catch (IOException failure) {
			connection.disconnect()
			throw new BeforeSendException(failure)
		}

		// Even obtaining the stream can send the request headers.
		if (content != null)
			connection.outputStream.withStream { stream -> stream.write(content) }

		return new Response(code: connection.responseCode, connection: connection)
	}

	private static HttpURLConnection openConnection(PreparedRequest request, boolean streaming) {
		Proxy route = request.proxy()
		URL url = request.url()
		HttpURLConnection connection = url.openConnection(route)
		if (!(route instanceof ProxyAuthentication))
			return connection

		boolean plainUpload = streaming && url.protocol == 'http' &&
			route.type() == Proxy.Type.HTTP && route instanceof BasicProxyAuthentication

		if (connection.respondsTo('setAuthenticator', Authenticator)) {
			// A connection-specific authenticator also isolates Java's credentials cache.
			connection.setAuthenticator(route.authenticator())
		} else if (!plainUpload) {
			// Java 8 only supports a process-wide authenticator for challenges.
			Authenticator.setDefault(route.authenticator())
		}

		// A 407 challenge would require replaying the upload. Never put this in origin headers.
		if (plainUpload && BasicProxyAuthentication.allowed())
			connection.setRequestProperty('Proxy-Authorization', route.basicAuthorization())
		return connection
	}

	private static void insecure(HttpsURLConnection connection) {
		TrustManager[] trustAll = new TrustManager[] {
			new X509TrustManager() {
				X509Certificate[] getAcceptedIssuers() { return null }
				void checkClientTrusted(X509Certificate[] certs, String authType) {}
				void checkServerTrusted(X509Certificate[] certs, String authType) {}
			}
		}

		SSLContext context = SSLContext.getInstance('TLS')
		context.init (
			null,
			trustAll,
			new SecureRandom()
		)
		connection.setSSLSocketFactory(context.socketFactory)
		connection.setHostnameVerifier({ String hostname, SSLSession session -> true } as HostnameVerifier)
	}
}
