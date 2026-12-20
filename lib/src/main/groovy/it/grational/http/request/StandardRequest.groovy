package it.grational.http.request

import java.nio.charset.Charset

import it.grational.http.response.HttpResponse
import it.grational.http.header.Authorization
import it.grational.url.UserInfo
import it.grational.http.shared.Constants

import java.util.regex.Matcher

/** Common preparation for the built-in HTTP methods. */
abstract class StandardRequest implements Preparable, Cloneable {

	private PreparedRequest prepared
	protected String    method
	protected URL       url
	protected Charset   charset = Constants.defaultCharset
	protected String    body
	private byte[]      binaryBody
	protected Map       parameters
	protected Proxy     proxy

	private static final String urlPattern =
		$/(?<protocol>[^:]{3,})://(?:[^/?#]*@)?(?<residual>.*)/$

	public StandardRequest() {}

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
		copy.parameters.cookies = new LinkedHashMap((Map) (parameters.cookies ?: [:]))
		copy.parameters.followRedirects = false
		return copy
	}

	@Override
	@groovy.transform.CompileStatic
	HttpRequest withPrepared(PreparedRequest request) {
		StandardRequest copy = copyForRedirect()
		copy.@prepared = request
		return copy
	}

	@Override
	boolean idempotent() {
		return (prepared?.method() ?: method) in ['GET', 'HEAD', 'PUT', 'DELETE', 'OPTIONS', 'TRACE']
	}

	@Override
	PreparedRequest prepare() {
		if (prepared != null) return prepared
		byte[] content = bodyBytes()
		if (content == null && method in ['POST', 'PUT', 'PATCH'])
			content = new byte[0]

		Map options = new LinkedHashMap(parameters)
		// Suspend the pin for this send only. Switching insecure off restores it.
		if (options.insecure)
			options.remove('trust')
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
		PreparedRequest request = prepare().forSending()
		Transport transport = request.options().transport ?: defaultTransport()
		return transport.send(request)
	}

	protected Transport defaultTransport() { new UrlConnectionTransport() }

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
		parameters.headers = PreparedRequest.withoutEntityHeaders(parameters.headers)
	}

	protected void appendContentTypeCharset(Map headers = [:]) {
		if (binaryBody != null)
			return
		def key = headers.keySet().find { it.equalsIgnoreCase('Content-Type') }
		if (key && headers[key] && !(headers[key] =~ /(?i)\bcharset\s*=/))
			headers[key] += "; charset=${charset.name().toLowerCase(Locale.ROOT)}"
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
		if (key == 'trust')
			ValidParameters.checkTrust(url, checked)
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
