package it.grational.http.request

import java.nio.charset.Charset

import it.grational.http.response.Response
import it.grational.http.response.HttpResponse
import it.grational.http.header.Authorization
import it.grational.url.UserInfo
import it.grational.proxy.BasicProxyAuthentication
import it.grational.proxy.ProxyAuthentication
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

	protected StandardRequest() {}

	protected StandardRequest(String method, ValidParameters args) {
		this.method = method
		this.url = args.url
		this.proxy = args.proxy
		this.parameters = args.options
		this.charset = parameters.charset ?: Constants.defaultCharset
		assignBody(args.payload)
	}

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

	PreparedRequest prepare() {
		byte[] content = bodyBytes()
		if (content == null && method in ['POST', 'PUT'])
			content = new byte[0]

		Map options = new LinkedHashMap(parameters)
		Map headers = new TreeMap(String.CASE_INSENSITIVE_ORDER)
		headers.putAll(options.remove('headers') ?: [:])
		Map cookies = options.remove('cookies')
		if (cookies)
			headers.Cookie = assembleCookies(cookies)
		URL target = url
		if (url.userInfo) {
			headers.putAll(addBasicAuth(url.userInfo))
			target = new URL(url.protocol, url.host, url.port, url.file)
		}
		appendContentTypeCharset(headers)
		return new PreparedRequest(method, target, headers, content, options, proxy)
	}

	@Override
	HttpResponse connect() {
		send(prepare())
	}

	protected HttpResponse send(PreparedRequest request) {
		byte[] content = request.body()
		Map parameters = request.options()
		HttpURLConnection connection = openConnection(request, content != null)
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
		if (parameters.containsKey('followRedirects'))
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

	/** Keep a snapshot for signing and for subsequent attempts. */
	protected void assignBody(Map params) {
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
		def checked = ValidParameters.option(key, value)
		if (key == 'proxy')
			proxy = checked
		else
			parameters[key] = checked
		if (key == 'charset')
			charset = value ?: Constants.defaultCharset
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
		String result = "method: ${method}\nhost: ${url.host}"
		if (body != null)
			result += "\nbody: ${body.length()} characters"
		if (binaryBody != null)
			result += "\nbody: ${binaryBody.length} bytes"
		return result
	}

}
