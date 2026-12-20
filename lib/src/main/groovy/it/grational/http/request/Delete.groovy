package it.grational.http.request

class Delete extends StandardRequest {

	Delete(URL url) {
		this([url: url])
	}

	Delete(URL url, Map params, Proxy proxy) {
		this([url: url, parameters: params, proxy: proxy])
	}

	Delete(Map params) {
		super('DELETE', new ValidParameters(params))
	}
}
