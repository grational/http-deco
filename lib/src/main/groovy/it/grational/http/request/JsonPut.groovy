package it.grational.http.request

import groovy.json.JsonOutput

class JsonPut extends Put {
	JsonPut(Map params) {
		super(JsonBody.from(params))
	}

	JsonPut(URL url, String json, Map params, Proxy proxy) {
		this([url: url, json: json, parameters: params, proxy: proxy])
	}

	JsonPut(URL url, String json) {
		this(url, json, [:], null)
	}

	JsonPut(URL url, def map) {
		this(url, JsonOutput.toJson(map), [:], null)
	}
}
