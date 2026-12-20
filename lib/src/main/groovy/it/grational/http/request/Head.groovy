package it.grational.http.request

class Head extends StandardRequest {

	Head(URL url) {
		this([url: url])
	}

	Head(URL url, Map params, Proxy proxy) {
		this([url: url, parameters: params, proxy: proxy])
	}

	Head(Map params) {
		super('HEAD', new ValidParameters(params))
	}
}
