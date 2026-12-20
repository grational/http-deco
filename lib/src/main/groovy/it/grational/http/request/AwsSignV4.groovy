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

	private final String service
	private final String region
	private final String accessKeyId
	private final String secretAccessKey
	private final String sessionToken
	private final String iso8601Date
	private final String iso8601Timestamp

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
			null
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
			null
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
		this.iso8601Date = date
		this.iso8601Timestamp = timestamp
	}

	@Override
	PreparedRequest prepare() {
		PreparedRequest request = super.prepare()
		if (request == null)
			throw new IllegalArgumentException('Signing requires a preparable request')
		return request.signedBy(this.&sign)
	}

	@Override
	HttpRequest withPrepared(PreparedRequest request) {
		// The signer already travels with the message, including on subsequent hops.
		return origin.withPrepared(request)
	}

	@Override
	HttpResponse connect() {
		return withPrepared(prepare()).connect()
	}

	private Map sign(PreparedRequest request) {
		byte[] payload = request.body()
		String hash = (payload != null ? payload : new byte[0]).digest(DIGEST_ALGORITHM)
		URL url = request.url()
		Map headers = new TreeMap(String.CASE_INSENSITIVE_ORDER)
		headers.putAll(request.headers())
		headers.Host = url.port < 0 || url.port == url.defaultPort ? url.host : "${url.host}:${url.port}"
		headers.putIfAbsent('X-Amz-Date', iso8601Timestamp ?: iso8601Timestamp())
		if (service == AWS_S3_SERVICE)
			headers['X-Amz-Content-Sha256'] = hash
		if (sessionToken)
			headers.putIfAbsent('X-Amz-Security-Token', sessionToken)

		String timestamp = headers['X-Amz-Date']
		String date = iso8601Date ?: timestamp.take(8)
		String scope = String.join('/', date, region, service, AWS4_REQUEST)
		Map selected = headers.collectEntries { k, v -> [(k.toLowerCase(Locale.ROOT)): v] }
			.findAll { k, v -> k ==~ /authority|content-type|host|x-amz-.*/ }.sort()
		if (selected.containsKey('authority')) selected.remove('host')
		String names = selected.keySet().join(';')
		String canonical = String.join('\n', request.method(), awsUrlEncode(url.path ?: '/', true),
			encodedSortedQueryString(url),
			selected.collect { k, v -> "${k}:${v.toString().trim().replaceAll(/ +/, ' ')}\n" }.join(),
			names, hash)
		String toSign = String.join('\n', HMAC_ALGORITHM, timestamp, scope,
			canonical.getBytes(UTF_8).digest(DIGEST_ALGORITHM))
		headers.Authorization = "${HMAC_ALGORITHM} Credential=${accessKeyId}/${scope}, " +
			"SignedHeaders=${names}, Signature=${signature(date, toSign)}"
		return headers
	}

	private String signature(String date, String toSign) {
		byte[] dateKey = hmac("AWS4${secretAccessKey}".getBytes(UTF_8), date)
		byte[] regionKey = hmac(dateKey, region)
		byte[] signingKey = hmac(hmac(regionKey, service), AWS4_REQUEST)
		return hmac(signingKey, toSign).encodeHex().toString()
	}

	private static byte[] hmac(byte[] key, String data) {
		Mac mac = Mac.getInstance('HmacSHA256')
		mac.init(new SecretKeySpec(key, 'HmacSHA256'))
		return mac.doFinal(data.getBytes(UTF_8))
	}

	private static String iso8601Timestamp() {
		DateTimeFormatter
			.ofPattern("uuuuMMdd'T'HHmmss'Z'", Locale.ROOT)
			.withZone(ZoneOffset.UTC)
			.format(Instant.now())
	}

	private String encodedSortedQueryString(URL url) {
		if (!url.query) return ''
		return url.query.split('&').collect { entry ->
			String[] pair = entry.split('=', 2)
			String key = URLDecoder.decode(pair[0].replace('+', '%2B'), 'UTF-8')
			String value = pair.length == 1 ? '' : URLDecoder.decode(pair[1].replace('+', '%2B'), 'UTF-8')
			awsUrlEncode(key) + '=' + awsUrlEncode(value)
		}.sort().join('&')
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
