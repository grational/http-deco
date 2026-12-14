package it.grational.http.request

import it.grational.http.shared.Constants

class Post extends StandardRequest {

	/**
	 * Primary Constructor
	 * <p>
	 * @param url the URL to connect to
	 * @param body the body to be passed to the url
	 * @param cp the connection parameters as specified here:
	 * http://docs.groovy-lang.org/latest/html/groovy-jdk/java/net/URL.html#getText(java.util.Map)
	 * https://mrhaki.blogspot.it/2011/09/groovy-goodness-use-connection.html
	 * <p>
	 * Next to the binary constructor a null body is ambiguous for Groovy:
	 * pass (String) null, or use the map constructor.
	 */
	Post (
		URL url,
		String body,
		Map params,
		Proxy proxy
	) {
		this.method = 'POST'
		this.url = url
		this.body = body
		this.parameters = params ?: [:]
		this.proxy = proxy
		this.charset = params.charset
			?: Constants.defaultCharset
	}

	/**
	 * Primary Constructor of a binary body
	 * <p>
	 * @param url the URL to connect to
	 * @param bytes the binary body to be passed to the url as it is, for example
	 * a photo or a PDF: give its Content-Type in the headers of params
	 * @param params the connection parameters, as for the text constructor
	 * @param proxy: an instance of the java.net.Proxy class or its local subtypes HttpProxy, HttpAuthProxy
	 */
	Post (
		URL url,
		byte[] bytes,
		Map params,
		Proxy proxy
	) {
		this(url, (String) null, params, proxy)
		this.withBytes(bytes)
	}

	/**
	 * Secondary Canonical Constructor
	 * <p>
	 * @param params containing:
	 * - url: the URL to connect to
	 */
	Post(URL url) {
		// typed: a bare null would be ambiguous between the text and binary constructors
		this(url, (String) null, [:], null)
	}

	/**
	 * Secondary Map Constructor
	 * <p>
	 * @param params containing:
	 * - url: the URL to connect to
	 * - body: the string body to be passed to the url
	 * - bytes: the binary body to be passed to the url as it is, for example a
	 *   photo or a PDF: give its Content-Type in headers. It cannot be combined with body
	 * - headers: custom headers to be sent with the request in Map format
	 * - connectTimeout: milliseconds to wait before closing the outgoing connection
	 * - readTimeout: milliseconds to wait before reading the response
	 * - parameters: the connection parameters as specified here:
	 * http://docs.groovy-lang.org/latest/html/groovy-jdk/java/net/URL.html#getText(java.util.Map)
	 * https://mrhaki.blogspot.it/2011/09/groovy-goodness-use-connection.html
	 * - proxy: an instance of the java.net.Proxy class or its local subtypes HttpProxy, HttpAuthProxy
	 */
	Post(Map params) {
		this (
			params.url,
			// typed: a missing body still chooses the text constructor
			(String) params.body,
			(params.parameters ?: [:]) << [
				connectTimeout: params.connectTimeout,
				readTimeout: params.readTimeout,
				headers: params.headers,
				cookies: params.cookies
			],
			params.proxy
		)
		this.withBytes(params.bytes)
	}

}
