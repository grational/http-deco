package it.grational.http.request

import java.nio.charset.Charset

import it.grational.http.response.Response
import it.grational.http.response.HttpResponse
import it.grational.http.header.Authorization
import it.grational.url.UserInfo
import it.grational.proxy.NoProxy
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
abstract class StandardRequest implements HttpRequest {

	protected String    method
	protected URL       url
	protected Charset   charset = Constants.defaultCharset
	protected String    body
	protected byte[]    bytes
	protected Map       parameters
	protected Proxy     proxy

	private static final String urlPattern =
		$/(?<protocol>[^:]{3,})://(?:[^/?#]*@)?(?<residual>.*)/$

	@Override
	HttpResponse connect() {
		Response result

		enableCookieManagementIfNeeded()

		if ( this.parameters.insecure )
			insecure()

		this.url.openConnection(proxyFromEnvironment()).with {
			requestMethod = this.method

			if (this.parameters.connectTimeout)
				setConnectTimeout ( // milliseconds
					this.parameters.connectTimeout
				)
			if (this.parameters.readTimeout)
				setReadTimeout ( // milliseconds
					this.parameters.readTimeout
				)
			if (this.parameters.containsKey('allowUserInteraction'))
				setAllowUserInteraction ( // boolean
					this.parameters.allowUserInteraction
				)
			if (this.parameters.containsKey('useCaches'))
				setUseCaches ( // boolean
					this.parameters.useCaches
				)
			if (this.parameters.containsKey('followRedirects'))
				setInstanceFollowRedirects ( // boolean
					this.parameters.followRedirects
				)

			if (!this.parameters.headers)
				this.parameters.headers = [:]

			if (this.url.userInfo)
				this.parameters.headers << this.addBasicAuth(this.url.userInfo)
			
			appendContentTypeCharset(this.parameters.headers)

			this.parameters.headers.each { k, v ->
				setRequestProperty(k,v)
			}

			if (this.parameters.cookies)
				setRequestProperty('Cookie',assembleCookies(this.parameters.cookies))

			if (this.bytes) {
				doOutput = true
				outputStream.withStream { OutputStream stream ->
					stream.write(this.bytes)
				}
			} else if (this.body) {
				doOutput = true
				outputStream.withWriter(charset.name()) { writer ->
					writer.write(this.body)
				}
			} else {
				connect()
			}
			result = new Response (
				code: responseCode,
				connection: delegate
			)
		}
		return result
	}

	/**
	 * Append the charset of a text body to its Content-Type.
	 * A binary body keeps the Content-Type exactly as given.
	 */
	protected void appendContentTypeCharset(Map headers = [:]) {
		if ( this.bytes != null )
			return
		if ( !headers['Content-Type'] )
			return
		if ( headers['Content-Type'].contains('charset') )
			return
		headers['Content-Type'] += "; charset=${this.charset.name().toLowerCase()}"
	}

	private void enableCookieManagementIfNeeded() {
		if ( !CookieHandler.default ) {
			CookieManager cm = new CookieManager()
			cm.cookiePolicy = CookiePolicy.ACCEPT_ALL
			CookieHandler.default = cm
		}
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
	 * Carry a binary body, written as it is: no charset encoding.
	 * A request carries either a text body or a binary one.
	 */
	protected HttpRequest withBytes(byte[] bytes) {
		if ( bytes != null && this.body != null )
			throw new IllegalArgumentException (
				"[${this.class.simpleName}] body and bytes cannot be combined"
			)
		this.bytes = bytes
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
		if (this.bytes != null)
			r += "\nbody: ${this.bytes.length} bytes"
		if (this.parameters)
			r += "\nparameters: ${this.parameters}"
		r += "\nproxy: ${this.proxy}"
		return r
	}

}
