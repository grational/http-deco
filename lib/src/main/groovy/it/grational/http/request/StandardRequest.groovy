package it.grational.http.request

import java.nio.charset.Charset

import it.grational.http.response.Response
import it.grational.http.response.HttpResponse
import it.grational.http.header.Authorization
import it.grational.url.UserInfo
import it.grational.proxy.BasicProxyAuthentication
import it.grational.proxy.NoProxy
import it.grational.proxy.ProxyAuthentication
import it.grational.proxy.EnvVar
import it.grational.proxy.EnvProxy
import it.grational.http.shared.Constants

import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSession
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import java.security.cert.X509Certificate
import java.security.SecureRandom

import java.util.regex.Matcher

/**
 * StandardRequest
 * This class is not instantiable since it requires some members to be defined.
 * The subclasses Get/Head/Delete/Post/Put define what is needed and they
 * are, therefore, instantiable.
 */
abstract class StandardRequest implements HttpRequest, Cloneable {

	protected String    method
	protected URL       url
	protected Charset   charset = Constants.defaultCharset
	protected String    body
	private byte[]      binaryBody
	protected Map       parameters
	protected Proxy     proxy

	private static final String urlPattern =
		$/(?<protocol>[^:]{3,})://(?:[^/?#]*@)?(?<residual>.*)/$

	@groovy.transform.CompileStatic
	protected StandardRequest copyForRedirect() {
		StandardRequest copy = (StandardRequest) super.clone()
		copy.parameters = new LinkedHashMap(parameters)
		copy.parameters.headers = new LinkedHashMap((Map) (parameters.headers ?: [:]))
		copy.parameters.followRedirects = false
		return copy
	}

	@Override
	boolean idempotent() {
		return method in ['GET', 'HEAD', 'PUT', 'DELETE', 'OPTIONS', 'TRACE']
	}

	@Override
	HttpResponse connect() {
		enableCookieManagementIfNeeded()
		if (parameters.insecure)
			insecure()

		byte[] content = bodyBytes()
		if (content == null && method in ['POST', 'PUT'])
			content = new byte[0]

		HttpURLConnection connection = openConnection(content != null)
		connection.requestMethod = method
		if (parameters.connectTimeout)
			connection.connectTimeout = parameters.connectTimeout
		if (parameters.readTimeout)
			connection.readTimeout = parameters.readTimeout
		if (parameters.containsKey('allowUserInteraction'))
			connection.allowUserInteraction = parameters.allowUserInteraction
		if (parameters.containsKey('useCaches'))
			connection.useCaches = parameters.useCaches
		if (parameters.containsKey('followRedirects'))
			connection.instanceFollowRedirects = parameters.followRedirects

		Map headers = new LinkedHashMap(parameters.headers ?: [:])
		if (url.userInfo)
			headers.putAll(addBasicAuth(url.userInfo))
		appendContentTypeCharset(headers)
		headers.each { key, value -> connection.setRequestProperty(key, value) }
		if (parameters.cookies)
			connection.setRequestProperty('Cookie', assembleCookies(parameters.cookies))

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

	/** Keep a snapshot for signing and for subsequent attempts. */
	protected void assignBody(Map params) {
		if (params.containsKey('bytes'))
			throw new IllegalArgumentException('Use body for binary content. The bytes parameter is unsupported.')
		def content = params.body
		if (content instanceof byte[]) {
			binaryBody = Arrays.copyOf(content, content.length)
			body = null
		} else {
			body = content
			binaryBody = null
		}
	}

	/** Encode text after subclasses have selected their charset and finalized the body. */
	protected byte[] bodyBytes() {
		if (binaryBody != null)
			return binaryBody
		return body ? body.getBytes(charset) : null
	}

	protected void clearBody() {
		body = null
		binaryBody = null
		parameters.headers = parameters.headers?.findAll { key, value ->
			!key.toLowerCase(Locale.ROOT).startsWith('content-') &&
				!key.equalsIgnoreCase('Transfer-Encoding')
		}
	}

	protected void appendContentTypeCharset(Map headers = [:]) {
		if (binaryBody != null)
			return
		def key = headers.keySet().find { it.equalsIgnoreCase('Content-Type') }
		if (key && headers[key] && !(headers[key] =~ /(?i)\bcharset\s*=/))
			headers[key] += "; charset=${charset.name().toLowerCase(Locale.ROOT)}"
	}

	private void enableCookieManagementIfNeeded() {
		if ( !CookieHandler.default ) {
			CookieManager cm = new CookieManager()
			cm.cookiePolicy = CookiePolicy.ACCEPT_ALL
			CookieHandler.default = cm
		}
	}

	private HttpURLConnection openConnection(boolean streaming) {
		Proxy route = proxyFromEnvironment()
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

	private Proxy proxyFromEnvironment() {
		Proxy result

		if (this.proxy)
			result = this.proxy
		else if ( new NoProxy().exclude(this.url) )
			result = Proxy.NO_PROXY
		else
			result = new EnvProxy (
				EnvVar.byURL(this.url).value(),
			).proxy()

		return result
	}

	private void insecure() {
		disableServerNameCheck()
		disableCertificateCheck()
		disableHostnameCheck()
	}

	private void disableServerNameCheck() {
		// docs: https://docs.oracle.com/javase/7/docs/technotes/guides/security/jsse/JSSERefGuide.html
		System.setProperty (
			'jsse.enableSNIExtension',
			'false'
		)
	}

	private void disableCertificateCheck() {
		TrustManager[] trustAll = new TrustManager[] {
			new X509TrustManager() {
				X509Certificate[] getAcceptedIssuers() { return null }
				void checkClientTrusted(X509Certificate[] certs, String authType) {}
				void checkServerTrusted(X509Certificate[] certs, String authType) {}
			}
		}

		SSLContext context = SSLContext.getInstance("SSL")
		context.init (
			null,
			trustAll,
			new SecureRandom()
		)
		HttpsURLConnection.setDefaultSSLSocketFactory (
			context.getSocketFactory()
		)
	}

	private void disableHostnameCheck() {
		HostnameVerifier alwaysValid = new HostnameVerifier() {
			public boolean verify(String hostname, SSLSession session) {
				return true
			}
		}

		HttpsURLConnection.setDefaultHostnameVerifier (
			alwaysValid
		)
	}

	protected Map addBasicAuth(String userInfo) {
		def (user,pass) = userInfo.tokenize(':')
		def auth = new Authorization (
			username: safeUrlDecode(user),
			password: safeUrlDecode(pass)
		)
		return [ (auth.name()): auth.value() ]
	}

	private String safeUrlDecode(String value) {
		try {
			URLDecoder.decode(value, 'UTF-8')
		} catch(IllegalArgumentException e) {
			value
		}
	}

	protected String assembleCookies(Map cookies) {
		cookies.collect { k, v -> "${k}=${v};" }.join(' ')
	}

	@Override
	public HttpRequest withHeader (
		String key,
		String value
	) {
		if ( !this.parameters.headers )
			this.parameters.headers = [:]
		this.parameters.headers << [(key): value]
		return this
	}

	@Override
	public HttpRequest withCookie (
		String key,
		String value
	) {
		if ( !this.parameters.cookies )
			this.parameters.cookies = [:]
		this.parameters.cookies << [(key): value]
		return this
	}

	@Override
	public HttpRequest withParameter (
		String key,
		def value
	) {
		if ( !this.parameters )
			this.parameters = [:]
		this.parameters << [(key): value]
		return this
	}

	protected HttpRequest withURL(URL url) {
		this.url = url
		return this
	}

	/**
	 * Replace basic authentication credentials using literal, unencoded values.
	 */
	@Override
	public HttpRequest withBasicAuth (
		String username,
		String password
	) {
		this.withUserInfo(new UserInfo(username, password))
	}

	/**
	 * Replace basic authentication credentials using explicitly encoded values.
	 */
	@Override
	public HttpRequest withEncodedBasicAuth (
		String username,
		String password
	) {
		this.withUserInfo(UserInfo.encoded(username, password))
	}

	private HttpRequest withUserInfo(UserInfo userInfo) {
		Matcher m = (url =~ urlPattern); m.find()
		this.url = "${m.group('protocol')}://${userInfo}@${m.group('residual')}".toURL()
		return this
	}

	@Override
	String toString() {
		String r
		r  = "method: ${this.method}"
		r += "\nurl: ${this.url}"
		if (this.body)
			r += "\nbody: ${this.body}"
		if (binaryBody != null)
			r += "\nbody: ${binaryBody.length} bytes"
		if (this.parameters)
			r += "\nparameters: ${this.parameters}"
		r += "\nproxy: ${this.proxy}"
		return r
	}

}
