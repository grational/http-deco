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
	 * Secondary Canonical Constructor
	 * <p>
	 * @param params containing:
	 * - url: the URL to connect to
	 */
	Post(URL url) {
		this(url, null, [:], null)
	}

	/**
	 * Secondary Map Constructor
	 * <p>
	 * @param params containing:
	 * - url: the URL to connect to
	 * - body: text encoded with parameters.charset, or a byte[] sent unchanged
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
			null,
			(params.parameters ?: [:]) << [
				connectTimeout: params.connectTimeout,
				readTimeout: params.readTimeout,
				headers: params.headers,
				cookies: params.cookies
			],
			params.proxy
		)
		assignBody(params)
	}

}
