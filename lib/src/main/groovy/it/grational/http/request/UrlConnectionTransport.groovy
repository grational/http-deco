package it.grational.http.request

import it.grational.http.response.Response
import it.grational.http.response.HttpResponse
import it.grational.proxy.BasicProxyAuthentication
import it.grational.proxy.ProxyAuthentication
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSession

/** The default transport on all supported Java versions. */
final class UrlConnectionTransport implements Transport {
	@Override
	HttpResponse send(PreparedRequest request) {
		byte[] content = request.body()
		Map parameters = request.options()
		HttpURLConnection connection = openConnection(request)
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

	private static HttpURLConnection openConnection(PreparedRequest request) {
		Proxy route = request.proxy()
		URL url = request.url()
		HttpURLConnection connection = url.openConnection(route)
		if (!(route instanceof ProxyAuthentication))
			return connection

		boolean plainBasic = url.protocol == 'http' &&
			route.type() == Proxy.Type.HTTP && route instanceof BasicProxyAuthentication

		if (connection.respondsTo('setAuthenticator', Authenticator)) {
			// A connection-specific authenticator also isolates Java's credentials cache.
			connection.setAuthenticator(route.authenticator())
		} else if (!plainBasic) {
			// Java 8 only supports a process-wide authenticator for challenges.
			Authenticator.setDefault(route.authenticator())
		}

		// HttpsURLConnection builds CONNECT independently. A manually supplied proxy
		// header could instead reach the service inside the tunnel.
		if (plainBasic && BasicProxyAuthentication.allowed())
			connection.setRequestProperty('Proxy-Authorization', route.basicAuthorization())
		return connection
	}

	private static void insecure(HttpsURLConnection connection) {
		connection.setSSLSocketFactory(InsecureTrust.context().socketFactory)
		connection.setHostnameVerifier({ String hostname, SSLSession session -> true } as HostnameVerifier)
	}
}
