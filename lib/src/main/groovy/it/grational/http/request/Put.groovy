package it.grational.http.request

class Put extends StandardRequest {

	Put(URL url) {
		this([url: url])
	}

	Put(URL url, String body, Map params, Proxy proxy) {
		this([url: url, body: body, parameters: params, proxy: proxy])
	}

	/** Accepts text or binary content through the same body key. */
	Put(Map params) {
		this(new ValidParameters(params, ['body']))
	}

	protected Put(ValidParameters params) {
		super('PUT', params)
	}
}
