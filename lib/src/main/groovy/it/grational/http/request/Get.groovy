package it.grational.http.request

class Get extends StandardRequest {

	Get(URL url) {
		this([url: url])
	}

	Get(URL url, Map params, Proxy proxy) {
		this([url: url, parameters: params, proxy: proxy])
	}

	Get(Map params) {
		super('GET', new ValidParameters(params))
	}
}
