package it.grational.http.request

import it.grational.http.response.HttpResponse
import java.net.URLEncoder
import java.net.URL
import java.time.format.DateTimeFormatter
import java.time.Instant
import java.time.ZoneOffset
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.util.regex.Pattern
import java.util.regex.Matcher
import static java.nio.charset.StandardCharsets.*

class AwsSignV4 extends FunctionalRequest {

	private String service
	private String region
	private String accessKeyId
	private String secretAccessKey
	private String sessionToken
	private String iso8601Date
	private String iso8601Timestamp

	private static final Pattern ENCODED_CHARACTERS_PATTERN = ~/[+*]|%7E|%2F/
	private static final String DIGEST_ALGORITHM = 'SHA-256'
	private static final String HMAC_ALGORITHM = 'AWS4-HMAC-SHA256'
	private static final String AWS4_REQUEST = 'aws4_request'
	private static final String AWS_S3_SERVICE = 's3'

	AwsSignV4(HttpRequest org) {
		this (
			org,
			System.getenv('AWS_SERVICE'),
			System.getenv('AWS_DEFAULT_REGION'),
			System.getenv('AWS_ACCESS_KEY_ID'),
			System.getenv('AWS_SECRET_ACCESS_KEY'),
			System.getenv('AWS_SESSION_TOKEN'),
			null,
			iso8601Timestamp()
		)
	}

	AwsSignV4 (
		HttpRequest org,
		String date,
		String timestamp
	) {
		this (
			org,
			System.getenv('AWS_SERVICE'),
			System.getenv('AWS_DEFAULT_REGION'),
			System.getenv('AWS_ACCESS_KEY_ID'),
			System.getenv('AWS_SECRET_ACCESS_KEY'),
			System.getenv('AWS_SESSION_TOKEN'),
			date,
			timestamp
		)
	}

	AwsSignV4 (
		HttpRequest org,
		String ser,
		String reg,
		String acc,
		String secr
	) {
		this (
			org,
			ser,
			reg,
			acc,
			secr,
			System.getenv('AWS_SESSION_TOKEN'),
			null,
			iso8601Timestamp()
		)
	}

	AwsSignV4 (
		HttpRequest org,
		String ser,
		String reg,
		String acc,
		String secr,
		String sess,
		String date,
		String timestamp
	) {
		this.origin = org
		this.service = ser ?: { throw new IllegalArgumentException("[${this.class.simpleName}] service parameter must be valid") }()
		this.region = reg ?: { throw new IllegalArgumentException("[${this.class.simpleName}] region parameter must be valid") }()
		this.accessKeyId = acc ?: { throw new IllegalArgumentException("[${this.class.simpleName}] access key id parameter must be valid") }()
		this.secretAccessKey = secr ?: { throw new IllegalArgumentException("[${this.class.simpleName}] secret access key parameter must be valid") }()
		this.sessionToken = sess
		this.iso8601Date = date ?: timestamp.take(8)
		this.iso8601Timestamp = timestamp
	}

	@Override
	public HttpResponse connect() {
		byte[] payload = origin.bodyBytes()
		String payloadHash = (payload != null ? payload : new byte[0]).digest(DIGEST_ALGORITHM)
		enrichHeaders(payloadHash)
		origin.withHeader (
			'Authorization',
			String.join(' ',
				HMAC_ALGORITHM,
				String.join(', ',
					"Credential=${accessKeyId}/${iso8601Date}/${region}/${service}/${AWS4_REQUEST}",
					"SignedHeaders=${signedHeaders()}",
					"Signature=${signature(payloadHash)}"
				)
			)
		).connect()
	}

	private void enrichHeaders(String payloadHash) {
		Map headers = new TreeMap(String.CASE_INSENSITIVE_ORDER)
		headers.putAll(origin.parameters.headers ?: [:])
		origin.appendContentTypeCharset(headers)
		URL url = origin.url
		String host = url.port < 0 || url.port == url.defaultPort ? url.host : "${url.host}:${url.port}"
		headers.putIfAbsent('Host', host)
		headers.putIfAbsent('X-Amz-Date', iso8601Timestamp)
		if (service == AWS_S3_SERVICE)
			headers['X-Amz-Content-Sha256'] = payloadHash
		if (sessionToken)
			headers.putIfAbsent('X-Amz-Security-Token', sessionToken)
		origin.withParameter('headers', headers)
	}

	private String signature(String payloadHash) {
		String seed = "AWS4${secretAccessKey}"
		byte[] dateKey = hmac(seed, iso8601Date)
		byte[] dateRegionKey = hmac(dateKey, region)
		byte[] dateRegionServiceKey = hmac(dateRegionKey, service)
		byte[] signingKey = hmac(dateRegionServiceKey, AWS4_REQUEST)
		return hmac(signingKey, stringToSign(payloadHash)).encodeHex()
	}

	private byte[] hmac (
		String key,
		String data
	) {
		this.hmac (
			key.getBytes(UTF_8),
			data.getBytes(UTF_8)
		)
	}

	private byte[] hmac (
		byte[] key,
		String data
	) {
		this.hmac (
			key,
			data.getBytes(UTF_8)
		)
	}

	private byte[] hmac (
		byte[] key,
		byte[] data,
		String algorithm = 'HmacSHA256'
	) {
		Mac mac = Mac.getInstance(algorithm)
		SecretKeySpec secretKeySpec = new SecretKeySpec (
			key,
			algorithm
		)
		mac.init(secretKeySpec)
		mac.doFinal(data)
	}

	private String stringToSign(String payloadHash) {
		String.join('\n',
			HMAC_ALGORITHM,
			iso8601Timestamp,
			String.join('/', iso8601Date, region, service, AWS4_REQUEST),
			canonicalRequest(payloadHash).getBytes(UTF_8).digest(DIGEST_ALGORITHM)
		)
	}

	private static String iso8601Timestamp() {
		DateTimeFormatter
			.ofPattern("uuuuMMdd'T'HHmmss'Z'", Locale.ROOT)
			.withZone(ZoneOffset.UTC)
			.format(Instant.now())
	}

	private String canonicalRequest(String payloadHash) {
		String.join('\n',
			origin.method,
			awsUrlEncode(origin.url.path ?: '/', true),
			encodedSortedQueryString(),
			sortedCanonicalHeaders(),
			signedHeaders(),
			payloadHash
		)
	}

	private String encodedSortedQueryString() {
		this.encodedQueryParams().sort().inject('') { s, k, v ->
			s += "${s ? '&' : ''}${k}=${v}"
		}
	}

	private Map encodedQueryParams() {
		this.queryParams().collectEntries { k, v ->
			[ (awsUrlEncode(k)): awsUrlEncode(v) ]
		}
	}

	private Map queryParams() {
		origin.url.query?.split('&')?.collectEntries { String entry ->
			List split = entry.split('=')
			String key = split[0]
			String value = split?[1] ?: ''
			[ (key): value ]
		} ?: [:]
	}

	private String sortedCanonicalHeaders() {
		filteredLowerCaseHeaders().sort().inject('') { s, h, v ->
			s += "${h}:${normalizeHeaderValue(v)}\n"
		}
	}

	private String normalizeHeaderValue(String v) {
		v.trim().replaceAll(/ +/, ' ')
	}

	private String signedHeaders() {
		filteredLowerCaseHeaders().sort().keySet().collect().inject('') { s, k ->
			s += "${s ? ';' : ''}${k}"
		}
	}

	private Map filteredLowerCaseHeaders() {
		Map fhs = lowerCaseHeaders().findAll { k, v ->
			k =~ /authority|content-type|host|x-amz-.*/
		}
		if ( fhs.containsKey('authority') )
			fhs.remove('host')
		return fhs
	}

	private Map lowerCaseHeaders() {
		origin.parameters.headers.collectEntries { k, v ->
			[ (k.toLowerCase(Locale.ROOT)): v ]
		}
	}

	private String awsUrlEncode (
		String value,
		Boolean path = false,
		String encoding = UTF_8.name()
	) {
		if (!value) return ""

		String encoded = URLEncoder.encode(value, encoding)

		Matcher matcher = ENCODED_CHARACTERS_PATTERN.matcher(encoded)
		StringBuffer buffer = new StringBuffer(encoded.length())

		while (matcher.find()) {
			String replacement = matcher.group(0)

			if ("+".equals(replacement)) {
				replacement = "%20"
			} else if ("*".equals(replacement)) {
				replacement = "%2A"
			} else if ("%7E".equals(replacement)) {
				replacement = "~"
			} else if (path && "%2F".equals(replacement)) {
				replacement = "/"
			}

			matcher.appendReplacement(buffer, replacement)
		}

		matcher.appendTail(buffer)
		return buffer.toString()
	}

}
