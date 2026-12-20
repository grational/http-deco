package it.grational.http.request

class Post extends StandardRequest {

	Post(URL url) {
		this([url: url])
	}

	Post(URL url, String body, Map params, Proxy proxy) {
		this([url: url, body: body, parameters: params, proxy: proxy])
	}

	/** Accepts text or binary content through the same body key. */
	Post(Map params) {
		this(new ValidParameters(params, ['body']))
	}

	protected Post(ValidParameters params) {
		super('POST', params)
	}
}
