package it.grational.http.request

class Patch extends StandardRequest {

	Patch(URL url) {
		this([url: url])
	}

	Patch(URL url, String body, Map params, Proxy proxy) {
		this([url: url, body: body, parameters: params, proxy: proxy])
	}

	/** Accepts text or binary content through the same body key. */
	Patch(Map params) {
		this(new ValidParameters(params, ['body']))
	}

	protected Patch(ValidParameters params) {
		super('PATCH', params)
	}

	@Override
	protected Transport defaultTransport() { new HttpClientTransport() }
}
