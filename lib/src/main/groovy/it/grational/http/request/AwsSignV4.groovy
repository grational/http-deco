package it.grational.http.request

import it.grational.http.response.HttpResponse
import java.net.URLEncoder
import java.net.URL
import java.time.format.DateTimeFormatter
import java.time.Instant
import java.time.ZoneOffset
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import static java.nio.charset.StandardCharsets.*

class AwsSignV4 extends FunctionalRequest {

	private final String service
	private final String region
	private final String accessKeyId
	private final String secretAccessKey
	private final String sessionToken
	private final String iso8601Date
	private final String iso8601Timestamp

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
		String canonical = String.join('\n', request.method(), canonicalPath(url),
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

	private String canonicalPath(URL url) {
		// Encode each segment separately. S3 objects keep the original escaping and empty segments.
		(url.path ?: '/').split('/', -1).collect { segment ->
			encode(service == AWS_S3_SERVICE ? decode(segment) : segment)
		}.join('/')
	}

	private static String encodedSortedQueryString(URL url) {
		if (!url.query) return ''
		return url.query.split('&').collect { entry ->
			String[] pair = entry.split('=', 2)
			[encode(decode(pair[0])), pair.length == 1 ? '' : encode(decode(pair[1]))]
		}.sort { first, second ->
			(first[0] <=> second[0]) ?: (first[1] <=> second[1])
		}.collect { it.join('=') }.join('&')
	}

	private static String decode(String part) {
		// In the request target a literal plus is data, unlike a form-encoded space.
		URLDecoder.decode(part.replace('+', '%2B'), UTF_8.name())
	}

	private static String encode(String part) {
		URLEncoder.encode(part, UTF_8.name()).replace('+', '%20').replace('*', '%2A').replace('%7E', '~')
	}
}
