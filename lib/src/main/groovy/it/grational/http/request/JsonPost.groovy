package it.grational.http.request

import groovy.json.JsonOutput

class JsonPost extends Post {
	JsonPost(Map params) {
		super(JsonBody.from(params))
	}

	JsonPost(URL url, String json, Map params, Proxy proxy) {
		this([url: url, json: json, parameters: params, proxy: proxy])
	}

	JsonPost(URL url, String json) {
		this(url, json, [:], null)
	}

	JsonPost(URL url, def map) {
		this(url, JsonOutput.toJson(map), [:], null)
	}
}
