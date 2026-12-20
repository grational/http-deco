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
	private final Closure<Map> signer

	@PackageScope
	PreparedRequest(String method, URL url, Map headers, byte[] body, Map options, Proxy proxy, Closure<Map> signer = null) {
		verb = method
		address = url
		Map copy = new TreeMap(String.CASE_INSENSITIVE_ORDER)
		headers.each { key, value -> copy[key.toString()] = value.toString() }
		// Only the selected transport may attach credentials to its proxy hop.
		copy.remove('Proxy-Authorization')
		fields = Collections.unmodifiableMap(copy)
		content = body == null ? null : Arrays.copyOf(body, body.length)
		settings = Collections.unmodifiableMap(new LinkedHashMap(options))
		route = proxy
		this.signer = signer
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

	@PackageScope
	PreparedRequest signedBy(Closure<Map> operation) {
		if (signer) throw new IllegalArgumentException('Cannot sign a request twice')
		return new PreparedRequest(verb, address, fields, content, settings + [followRedirects: false], route, operation)
	}

	@PackageScope
	PreparedRequest forSending() {
		return signer == null ? this :
			new PreparedRequest(verb, address, signer.call(this), content, settings, route)
	}

	@PackageScope
	PreparedRequest manual() {
		new PreparedRequest(verb, address, fields, content, settings + [followRedirects: false], route, signer)
	}

	@PackageScope
	PreparedRequest redirect(URL target, boolean seeOther) {
		if (!(target.protocol in ['http', 'https']) || target.userInfo ||
				(address.protocol == 'https' && target.protocol == 'http'))
			return null
		Map headers = fields
		if (!sameOrigin(address, target)) {
			if (signer || settings.trust || fields.containsKey('X-Amz-Date') || (!seeOther && !(verb in ['GET', 'HEAD'])))
				return null
			headers = [:]
		}
		if (seeOther)
			headers = withoutEntityHeaders(headers)
		return new PreparedRequest(seeOther && verb != 'HEAD' ? 'GET' : verb, target,
			headers, seeOther ? null : content, settings, route, signer)
	}

	@PackageScope
	static Map withoutEntityHeaders(Map headers) {
		headers?.findAll { key, value ->
			!key.toLowerCase(Locale.ROOT).startsWith('content-') && !key.equalsIgnoreCase('Transfer-Encoding')
		}
	}

	private static boolean sameOrigin(URL first, URL second) {
		first.protocol == second.protocol && first.host.equalsIgnoreCase(second.host) &&
			(first.port < 0 ? first.defaultPort : first.port) == (second.port < 0 ? second.defaultPort : second.port)
	}
}
