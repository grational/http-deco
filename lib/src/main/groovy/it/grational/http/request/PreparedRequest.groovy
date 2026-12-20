package it.grational.http.request

import groovy.transform.PackageScope
import it.grational.proxy.EnvProxy
import it.grational.proxy.EnvVar
import it.grational.proxy.NoProxy

/** Immutable wire data. A null body means no entity, an empty array means a zero-length entity. */
final class PreparedRequest {
	private final String verb
	private final URL address
	private final Map<String, String> fields
	private final byte[] content
	private final Map settings
	private final Proxy route

	@PackageScope
	PreparedRequest(String method, URL url, Map headers, byte[] body, Map options, Proxy proxy) {
		verb = method
		address = url
		Map copy = new TreeMap(String.CASE_INSENSITIVE_ORDER)
		headers.each { key, value -> copy[key.toString()] = value.toString() }
		fields = Collections.unmodifiableMap(copy)
		content = body == null ? null : Arrays.copyOf(body, body.length)
		settings = Collections.unmodifiableMap(new LinkedHashMap(options))
		route = proxy
	}

	String method() { verb }
	URL url() { address }
	Map<String, String> headers() { fields }
	Map options() { settings }
	byte[] body() { content == null ? null : Arrays.copyOf(content, content.length) }

	Proxy proxy() {
		if (route != null) return route
		if (new NoProxy().exclude(address)) return Proxy.NO_PROXY
		return new EnvProxy(EnvVar.byURL(address).value()).proxy()
	}
}
