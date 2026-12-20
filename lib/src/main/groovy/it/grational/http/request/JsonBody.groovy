package it.grational.http.request

import groovy.json.JsonOutput
import groovy.transform.PackageScope

/** Convert only after the common parameter checks have succeeded. */
@PackageScope
final class JsonBody {
	static ValidParameters from(Map params) {
		def checked = new ValidParameters(params, ['json', 'map'], true)
		def data = checked.payload
		data.body = data.containsKey('json') ? data.json : JsonOutput.toJson(data.map)
		checked.options.headers = (checked.options.headers ?: [:]) + ['Content-Type': 'application/json']
		return checked
	}
}
