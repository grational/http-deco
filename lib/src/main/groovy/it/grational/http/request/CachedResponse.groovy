package it.grational.http.request

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import groovy.transform.PackageScope
import it.grational.http.response.HttpResponse
import it.grational.http.response.StoredResponse
import static java.nio.charset.StandardCharsets.UTF_8

/** The container contract is text-only, even for compressed or binary content. */
@PackageScope
final class CachedResponse {
	private static final String FORMAT = 'http-deco/2\n'

	static String encode(HttpResponse response) {
		URL url = response.url()
		if (url?.userInfo)
			url = new URL(url.protocol, url.host, url.port, url.file)
		byte[] data = response.error() ? response.bytes(false) : response.bytes()
		return FORMAT + JsonOutput.toJson([
			url: url?.toExternalForm(), code: response.code(), error: response.error(),
			headers: response.headers() ?: [:], body: Base64.encoder.encodeToString(data)
		])
	}

	static HttpResponse decode(String entry) {
		if (entry.startsWith(FORMAT)) {
			def record = new JsonSlurper().parseText(entry.substring(FORMAT.length()))
			return new StoredResponse(record.url?.toURL(), record.code, record.headers,
				Base64.decoder.decode(record.body), record.error)
		}
		// Pre-existing entries contain just a status line and text.
		int split = entry.indexOf('\n')
		if (split < 0) throw new IllegalArgumentException('Malformed cache entry')
		return new StoredResponse(null, entry.substring(0, split).trim().toInteger(), [:],
			entry.substring(split + 1).getBytes(UTF_8))
	}
}
