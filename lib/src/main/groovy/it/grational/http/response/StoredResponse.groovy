package it.grational.http.response

import groovy.json.JsonSlurper
import java.nio.charset.Charset

/** A complete, repeatable response. Header values are ordered most recent first. */
final class StoredResponse extends HttpResponse.StandardResponse {
	private final URL location
	private final Map<String, List<String>> fields
	private final byte[] content

	StoredResponse(URL url, int status, Map headers, byte[] data, boolean failed = false) {
		location = url
		code = status
		error = failed || status >= 400
		if (error)
			exception = new IOException("HTTP error ${status}")
		content = Arrays.copyOf(data, data.length)
		Map copy = new TreeMap(String.CASE_INSENSITIVE_ORDER)
		headers.each { name, values ->
			if (name != null)
				copy[name] = Collections.unmodifiableList(new ArrayList(values))
		}
		fields = Collections.unmodifiableMap(copy)
	}

	@Override URL url() { location }
	@Override Boolean error() { error }
	@Override Map<String, List<String>> headers() { fields }
	@Override String header(String name) { fields[name] ? fields[name].first() : null }

	@Override Throwable exception() {
		if (!error) throw new IllegalStateException('No response error')
		return exception
	}

	@Override byte[] bytes(Boolean exceptions) {
		if (exceptions && error) throw exception
		return Arrays.copyOf(content, content.length)
	}

	@Override String text(Charset charset, Boolean exceptions) {
		if (exceptions && error) throw exception
		return new String(content, charset)
	}

	@Override <T> T jsonObject(Class<T> type, Charset charset, Boolean exceptions) {
		new JsonSlurper().parseText(text(charset, exceptions)).asType(type)
	}
}
