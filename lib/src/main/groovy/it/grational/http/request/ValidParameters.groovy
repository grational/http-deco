package it.grational.http.request

import groovy.transform.PackageScope
import java.nio.charset.Charset

/** The request grammar. Header names, cookies and application payloads are opaque. */
@PackageScope
final class ValidParameters {
	private static final List TIMEOUTS = ['connectTimeout', 'readTimeout']
	private static final List FLAGS = ['followRedirects', 'allowUserInteraction', 'useCaches', 'insecure']
	private static final List MAPS = ['headers', 'cookies']
	private static final List OPTIONS = TIMEOUTS + FLAGS + MAPS + ['charset', 'proxy', 'transport', 'trust']

	final URL url
	final Proxy proxy
	final Map options
	final Map payload

	ValidParameters(Map input, List fields = [], boolean requireOne = false) {
		if (input == null || input.url == null)
			throw new IllegalArgumentException("Missing required parameter 'url'")
		if (input.containsKey('bytes'))
			throw new IllegalArgumentException("Use 'body' for binary content instead of 'bytes'")
		if (fields.contains('json') && input.containsKey('body'))
			throw new IllegalArgumentException("Unsupported 'body'. Use 'map' for objects or 'json' for serialized content.")
		checkKeys(input, ['url', 'parameters'] + OPTIONS + fields)
		if (input.parameters != null && !(input.parameters instanceof Map))
			invalid('parameters')
		if (!(input.url instanceof URL || input.url instanceof CharSequence))
			invalid('url')
		try {
			url = input.url instanceof URL ? input.url : new URL(input.url.toString())
		} catch (MalformedURLException ignored) {
			throw new IllegalArgumentException("Invalid parameter 'url'")
		}
		if (!(url.protocol in ['http', 'https']) || !url.host)
			invalid('url')
		options = new LinkedHashMap(input.parameters ?: [:])
		options.putAll(input.subMap(OPTIONS))
		options.replaceAll { key, value -> option(key, value) }
		checkTrust(url, options.trust, options.insecure)
		proxy = options.remove('proxy')
		payload = input.subMap(fields)
		if (requireOne && (payload.size() != 1 || payload.values().first() == null))
			throw new IllegalArgumentException("Specify exactly one of ${fields.join(', ')}")
		if (payload.body != null && !(payload.body instanceof CharSequence || payload.body instanceof byte[]))
			invalid('body')
		if (payload.json != null && !(payload.json instanceof CharSequence))
			invalid('json')
		if (payload.form != null && !(payload.form instanceof Map))
			invalid('form')
	}

	static Object option(String key, Object value) {
		checkKey(key, OPTIONS)
		if (key == 'proxy' && value != null && !(value instanceof Proxy))
			invalid(key)
		if (value == null)
			return null
		if (key == 'trust' && !(value instanceof TrustedCertificate))
			invalid(key)
		if (key == 'transport' && !(value instanceof Transport))
			invalid(key)
		if (key in FLAGS && !(value instanceof Boolean))
			invalid(key)
		if (key in TIMEOUTS) {
			if (!(value instanceof Number) || value < 0 || value > Integer.MAX_VALUE || value != value.intValue())
				invalid(key)
			return value.intValue()
		}
		if (key in MAPS) {
			if (!(value instanceof Map))
				invalid(key)
			return new LinkedHashMap(value)
		}
		if (key == 'charset' && !(value instanceof Charset))
			invalid(key)
		return value
	}

	static void checkTrust(URL url, Object trust, Boolean insecure) {
		if (trust != null && (url.protocol != 'https' || insecure))
			throw new IllegalArgumentException("'trust' requires HTTPS and cannot be combined with 'insecure'")
	}

	private static void invalid(String key) {
		throw new IllegalArgumentException("Invalid parameter '${key}'")
	}

	private static void checkKeys(Map args, List allowed) {
		args.keySet().each { checkKey(it, allowed) }
	}

	private static void checkKey(Object key, List allowed) {
		if (key in allowed)
			return
		String name = String.valueOf(key)
		String suggestion = allowed.find { String word ->
			word.equalsIgnoreCase(name) || (word.length() == name.length() + 1 &&
				(0..<word.length()).any { i -> word.substring(0, i) + word.substring(i + 1) == name })
		}
		String hint = suggestion ? "Did you mean '${suggestion}'?" : "Allowed: ${allowed.join(', ')}"
		throw new IllegalArgumentException("Unknown parameter '${name}'. ${hint}")
	}
}
