package it.grational.http.request

import groovy.json.JsonOutput

class JsonPatch extends Patch {
	JsonPatch(Map params) {
		super(JsonBody.from(params))
	}

	JsonPatch(URL url, String json, Map params, Proxy proxy) {
		this([url: url, json: json, parameters: params, proxy: proxy])
	}

	JsonPatch(URL url, String json) {
		this(url, json, [:], null)
	}

	JsonPatch(URL url, def map) {
		this(url, JsonOutput.toJson(map), [:], null)
	}
}
