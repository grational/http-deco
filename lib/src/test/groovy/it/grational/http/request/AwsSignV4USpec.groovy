package it.grational.http.request

import spock.lang.*

import it.grational.proxy.HttpAuthProxy
import it.grational.proxy.HttpProxy
import it.grational.http.response.HttpResponse
import it.grational.test.Environment
import static java.net.HttpURLConnection.*

import it.grational.test.MockServer
import static com.github.tomakehurst.wiremock.client.WireMock.*
import com.github.tomakehurst.wiremock.client.BasicCredentials

class AwsSignV4USpec extends Specification {

	@Shared MockServer ms
	@Shared String commonPath = '/path/to/resource'
	@Shared String commonBody = '{"id":"id_value","object":{"key":"value"}}'
	@Shared String commonAccessKeyId = 'AKIAIOSFODNN7EXAMPLE'
	@Shared String commonSecretAccessKey = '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'
	@Shared String commonRegion = 'eu-west-1'
	@Shared String commonService = 'execute-api'
	@Shared String commonEmptyAccessToken = ''

	def setupSpec() {
		ms = new MockServer(port: 4444)
		ms.start()
	}

	def cleanupSpec() {
		ms.stop()
	}

	def "Should add the appropriate aws sign v4 headers to the request with a couple of query params"() {
		given:
			String query = 'q1=v1&q2=v2'
			String relativeReference = "${commonPath}?${query}"
			URL url = "http://localhost:4444${relativeReference}".toURL()
		and:
			String timestamp = '20231027T172621Z'
			String date = timestamp.take(8)

		when:
			new AwsSignV4 (
				new JsonPost (
					url: url,
					json: commonBody
				),
				commonService,
				commonRegion,
				commonAccessKeyId,
				commonSecretAccessKey,
				commonEmptyAccessToken,
				date,
				timestamp
			).connect()

		then:
			ms.verify (
				1,
				postRequestedFor (
					urlEqualTo(relativeReference)
				)
				.withHeader('Host', matching('localhost:4444'))
				.withHeader('Content-Type', containing('application/json'))
				.withHeader('X-Amz-Date', matching(timestamp))
				.withHeader (
					'Authorization',
					matching (
						String.join(' ',
							'AWS4-HMAC-SHA256',
							String.join(', ',
								"Credential=${commonAccessKeyId}/${date}/${commonRegion}/${commonService}/aws4_request",
								'SignedHeaders=content-type;host;x-amz-date',
								'Signature=c9d14f0af9ef563ed4c02e9fb34f2006fa22ae43b57f6c81068989a14cbfb270'
							)
						)
					)
				)
			)
	}

	// NOTE: the curl 7.81.0 implementation is incorrect for a single no-value query parameters
	def "Should add the appropiate headers to the request with a single no-value query parameter and env variables"() {
		given:
			String query = 'q3'
			String relativeReference = "${commonPath}?${query}"
			URL url = "http://localhost:4444${relativeReference}".toURL()
			String timestamp = '20231029T092650Z'
			String date = timestamp.take(8)
		and:
			def env = new Environment (
				AWS_SERVICE: commonService,
				AWS_DEFAULT_REGION: commonRegion,
				AWS_ACCESS_KEY_ID: commonAccessKeyId,
				AWS_SECRET_ACCESS_KEY: commonSecretAccessKey
			)
			env.insert()

		when:
			new AwsSignV4 (
				new JsonPost (
					url: url,
					json: commonBody
				),
				date,
				timestamp
			).connect()

		then:
			ms.verify (
				1,
				postRequestedFor (
					urlEqualTo(relativeReference)
				)
				.withHeader('Host', matching('localhost:4444'))
				.withHeader('Content-Type', containing('application/json'))
				.withHeader('X-Amz-Date', matching(timestamp))
				.withHeader (
					'Authorization',
					matching (
						String.join(' ',
							'AWS4-HMAC-SHA256',
							String.join(', ',
								"Credential=${commonAccessKeyId}/${date}/${commonRegion}/${commonService}/aws4_request",
								'SignedHeaders=content-type;host;x-amz-date',
								'Signature=3b28efac7b2dfe3859cb4b91271e34aada6183284985a06c140181757e2e792d'
							)
						)
					)
				)
			 )
	}

	// Signatures computed independently with Botocore for localhost:4444.
	def 'signs the transmitted #kind for #service'() {
		given:
			def content = [
				text: 'caffè',
				empty: new byte[0],
				binary: (0..255).collect { it as byte } as byte[]
			][kind]
			def expected = kind == 'text' ? 'caffè'.getBytes('ISO-8859-1') : content
			def mediaType = kind == 'text' ? 'text/plain' : 'application/octet-stream'
			def request = new Put(
				url: new URI('http://localhost:4444/upload').toURL(),
				headers: ['Content-Type': mediaType],
				parameters: [charset: java.nio.charset.StandardCharsets.ISO_8859_1],
				body: content,
				proxy: Proxy.NO_PROXY
			)
			ms.stubFor(put(urlEqualTo('/upload')).willReturn(ok()))

		when:
			def response = signed(request, service).connect()

		then:
			response.code() == 200
			def received = ms.allServeEvents.first().request
			received.body == expected
			received.getHeader('Authorization').endsWith("Signature=${signature}")
			received.getHeader('X-Amz-Content-Sha256') == (service == 's3' ? expected.digest('SHA-256') : null)

		where:
			service       | kind     || signature
			'execute-api' | 'binary' || 'c65c327c583da9a712ebb6404a88a47531eae4a2392ab2e9f1b0386e4b256328'
			'execute-api' | 'text'   || '1f086032897017a602f6b1e911d52294c2b3da5690b2a4b53e99e6143233102d'
			'execute-api' | 'empty'  || '9834985c700a8530a7cb66bf4118c8c67934ec5b67dbbd45cc2c691306b31e09'
			's3'          | 'binary' || '02b3e1294d7e64a37f84c24975280adbb6d4ab28f816b768090a99ae17689035'
			's3'          | 'text'   || 'd0f03cf3c4c1a58829ee7991b1746b09419bb4b8c3dd577a5d4f2000168a8c14'
			's3'          | 'empty'  || 'e99a62d71c15be535f81b64d2e7e58dfe040d89fa289b9c3dd23f93533bc981b'
	}

	def 'signs a bodyless request to #service without explicit headers'() {
		given:
			def request = new Get(url: new URI('http://localhost:4444').toURL(), proxy: Proxy.NO_PROXY)
			ms.stubFor(get(urlEqualTo('/')).willReturn(ok()))

		when:
			def response = signed(request, service).connect()

		then:
			response.code() == 200
			ms.allServeEvents.first().request.getHeader('Authorization').endsWith("Signature=${signature}")

		where:
			service       || signature
			'execute-api' || '1b9d36f677b99b27d05483801bed2c093e4a69fdffff85fdcabc97406084401a'
			's3'          || 'e04a66fb7e5f4063fa2dc61da2f68319c205ecbe29ee581087f2fa54dca6b674'
	}

	// Retain the original signatures when the port really is the default.
	def 'omits the default port when signing #address'() {
		given:
			def request = new CapturedPost(url: new URI(address).toURL(), json: commonBody)

		when:
			def response = new AwsSignV4(
				request, commonService, commonRegion, commonAccessKeyId, commonSecretAccessKey,
				commonEmptyAccessToken, null, timestamp
			).connect()

		then:
			response.text().endsWith("Signature=${expected}")

		where:
			address                                             | timestamp          || expected
			'http://localhost:80/path/to/resource?q1=v1&q2=v2'  | '20231027T172621Z' || '6f5b99a18d22639f5c2f2b2ef1629cdf6a7e10eb77599efedf490d6de4b064e1'
			'https://localhost/path/to/resource?q3'             | '20231029T092650Z' || 'f6b56a48c08d26bcfc153d91063f04923df35bd4d4384172c5979b0018624d69'
	}

	private static class CapturedPost extends JsonPost {
		CapturedPost(Map params) {
			super(params)
		}

		@Override
		protected HttpResponse send(PreparedRequest request) {
			def content = request.headers().Authorization.getBytes('UTF-8')
			new HttpResponse.CustomResponse(200, new ByteArrayInputStream(content))
		}
	}

	private AwsSignV4 signed(HttpRequest request, String service) {
		new AwsSignV4(
			request, service, commonRegion, commonAccessKeyId, commonSecretAccessKey,
			commonEmptyAccessToken, '20231027', '20231027T172621Z'
		)
	}
}
