package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import spock.lang.Specification

import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import static com.github.tomakehurst.wiremock.http.Fault.EMPTY_RESPONSE
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED
import static java.nio.charset.StandardCharsets.UTF_8

class SafePostUSpec extends Specification {
	private final WireMockServer server = new WireMockServer(options().bindAddress('127.0.0.1').dynamicPort())
	private URL target
	private final byte[] payload = [0xff, 0x00, 0x80, 0x12] as byte[]

	def setup() {
		server.start()
		target = new URI(server.baseUrl() + '/order').toURL()
	}

	def cleanup() {
		server.stop()
	}

	def 'a #type.simpleName returning #status remains readable after one attempt'() {
		given:
			server.stubFor(post(urlEqualTo('/order')).willReturn(
				aResponse().withStatus(status).withBody('already handled')))
			def input = [url: target, proxy: Proxy.NO_PROXY]
			def content = [(Post): [body: 'data'], (JsonPost): [map: [id: 42]], (FormUrlencodedPost): [form: [id: '42']]]
			def request = type.newInstance(input + content[type])

		when:
			def response = new Retry(request, 3, { n, max -> assert false }).connect()

		then:
			response.code() == status
			response.error()
			response.text(false) == 'already handled'
			server.verify(1, postRequestedFor(urlEqualTo('/order')))

		where:
			type               | status
			Post               | 500
			JsonPost           | 503
			FormUrlencodedPost | 502
			Post               | 422
	}

	def 'reading the #framing body Java discards from a #status to a #type.simpleName fails after one attempt'() {
		given:
			server.stubFor(any(urlEqualTo('/order')).willReturn(framing == 'chunked' ?
				refusal(status) : refusal(status).withHeader('Content-Length', '13')))
			def response = new Retry(type.newInstance(url: target, body: payload, proxy: Proxy.NO_PROXY),
				new FullRetry(), 3, { n, max -> assert false }).connect()

		expect:
			response.code() == status
			response.error()
			response.header('X-Reason') == 'expired'

		when:
			response.text(false)

		then:
			def failure = thrown(IOException)
			failure.message.contains('HttpClientTransport')
			failure.cause instanceof HttpRetryException
			server.verify(1, anyRequestedFor(urlEqualTo('/order')))

		where:
			type | status | framing
			Post | 401    | 'chunked'
			Post | 401    | 'fixed-length'
			Post | 407    | 'chunked'
			Put  | 401    | 'chunked'
	}

	private static refusal(int status) {
		aResponse().withStatus(status).withHeader('X-Reason', 'expired').withBody('token expired')
	}

	def 'a lost response never duplicates a #kind POST even without a retry decorator'() {
		given:
			server.stubFor(post(urlEqualTo('/order')).willReturn(aResponse().withFault(EMPTY_RESPONSE)))
			def post = new Post(url: target, body: body, proxy: Proxy.NO_PROXY, readTimeout: 2500)
			def request = wrapped ? new Retry(post, 3, { n, max -> }) : post

		when:
			request.connect()

		then:
			thrown(IOException)
			server.verify(1, postRequestedFor(urlEqualTo('/order')).withRequestBody(binaryEqualTo(expected)))

		where:
			kind       | body          | wrapped | expected
			'text'     | 'caffè'       | false   | 'caffè'.getBytes(UTF_8)
			'absent'   | null          | false   | new byte[0]
			'empty'    | new byte[0]   | true    | new byte[0]
			'binary'   | [0, -1] as byte[] | true | [0, -1] as byte[]
	}

	def 'a POST needs explicit permission to repeat its body after #status (#wrapper)'() {
		given:
			server.stubFor(post(urlEqualTo('/order')).willReturn(
				aResponse().withStatus(status).withHeader('Location', '/destination')))
			server.stubFor(any(urlEqualTo('/destination')).willReturn(ok()))
			def upload = new Post(url: target, body: payload, proxy: Proxy.NO_PROXY)
			def request = wrapper == 'plain' ? upload : new Redirections(upload)

		when:
			def response = request.connect()

		then:
			response.code() == status
			server.verify(1, postRequestedFor(urlEqualTo('/order')))
			server.verify(0, anyRequestedFor(urlEqualTo('/destination')))

		where:
			status | wrapper
			301    | 'explicit'
			302    | 'explicit'
			307    | 'explicit'
			308    | 'explicit'
			303    | 'plain'
			307    | 'plain'
			302    | 'plain'
	}

	def 'a 303 retries only the GET when Retry is inside Redirections and never mutates the POST'() {
		given:
			server.stubFor(post(urlEqualTo('/order')).willReturn(
				aResponse().withStatus(303).withHeader('Location', '/result?key=a+b%2Fc')))
			def destination = urlEqualTo('/result?key=a+b%2Fc')
			server.stubFor(get(destination).inScenario('pending').whenScenarioStateIs(STARTED)
				.willReturn(aResponse().withStatus(503)).willSetStateTo('ready'))
			server.stubFor(get(destination).inScenario('pending').whenScenarioStateIs('ready')
				.willReturn(ok('ready')))
			def upload = new Post(url: target, body: payload, proxy: Proxy.NO_PROXY,
				headers: ['Content-Type': 'image/jpeg', 'Content-Encoding': 'identity'])
			def waits = []
			def operation = new Redirections(new Retry(upload, 2, { n, max -> waits << n }))

		expect:
			operation.connect().text() == 'ready'
			operation.connect().text() == 'ready'
			waits == [1]
			server.verify(2, postRequestedFor(urlEqualTo('/order')).withRequestBody(binaryEqualTo(payload))
				.withHeader('Content-Type', equalTo('image/jpeg')))
			server.verify(3, getRequestedFor(destination).withHeader('Content-Type', absent())
				.withHeader('Content-Encoding', absent()))
			!upload.parameters.containsKey('followRedirects')
			!upload.idempotent()
	}

	def 'a connection failure at the next destination cannot mark the original POST unsent'() {
		given:
			def listener = new ServerSocket(0, 1, InetAddress.getByName('127.0.0.1'))
			def location = "http://127.0.0.1:${listener.localPort}/result"
			listener.close()
			server.stubFor(post(urlEqualTo('/order')).willReturn(
				aResponse().withStatus(303).withHeader('Location', location)))
			def request = new Redirections(new Post(url: target, body: payload, proxy: Proxy.NO_PROXY))

		when:
			new Retry(request, 3, { n, max -> assert false }).connect()

		then:
			thrown(ConnectException)
			server.verify(1, postRequestedFor(urlEqualTo('/order')))
	}

	def 'a cross-origin #status cannot transfer the POST payload or credentials'() {
		given:
			def other = new WireMockServer(options().bindAddress('127.0.0.1').dynamicPort())
			other.start()
			other.stubFor(any(anyUrl()).willReturn(ok('done')))
			server.stubFor(post(urlEqualTo('/order')).willReturn(aResponse().withStatus(status)
				.withHeader('Location', other.baseUrl() + '/there')))
			def request = new Post(url: target, body: payload, proxy: Proxy.NO_PROXY,
				headers: ['X-Api-Key': 'private'], cookies: [id: 'private']).withBasicAuth('user', 'pass')

		when:
			def response = new Redirections(request, new FullRetry()).connect()

		then:
			response.code() == (status == 303 ? 200 : status)
			server.verify(1, postRequestedFor(urlEqualTo('/order')))
			if (status == 303) {
				other.verify(1, getRequestedFor(urlEqualTo('/there'))
					.withHeader('Authorization', absent()).withHeader('Cookie', absent())
					.withHeader('X-Api-Key', absent()).withHeader('Proxy-Authorization', absent()))
			}
			other.allServeEvents.size() == (status == 303 ? 1 : 0)

		cleanup:
			other?.stop()

		where:
			status << [303, 307, 308]
	}

	def 'a method-preserving redirect needs its own permission with Retry on either side'() {
		given:
			server.stubFor(post(urlEqualTo('/order')).willReturn(
				aResponse().withStatus(307).withHeader('Location', '/target')))
			server.stubFor(post(urlEqualTo('/target')).willReturn(ok()))
			def upload = new Post(url: target, body: payload, proxy: Proxy.NO_PROXY)
			def operation = inside ? new Redirections(new Retry(upload, new FullRetry())) :
				new Retry(new Redirections(upload), new FullRetry())

		expect:
			operation.connect().code() == 307
			server.verify(1, postRequestedFor(urlEqualTo('/order')))
			server.verify(0, anyRequestedFor(urlEqualTo('/target')))

		where:
			inside << [false, true]
	}

	def 'a #status is terminal even with FullRetry'() {
		given:
			server.stubFor(post(urlEqualTo('/order')).willReturn(aResponse().withStatus(status)
				.withHeader('WWW-Authenticate', 'Basic realm="test"')))
			def upload = new Post(url: target, body: payload, proxy: Proxy.NO_PROXY)

		expect:
			new Retry(upload, new FullRetry(), 2, { n, max -> assert false }).connect().code() == status
			server.verify(1, postRequestedFor(urlEqualTo('/order')))

		where:
			status << [400, 401, 403, 407, 429]
	}

	def 'FullRetry respects the attempt limit even when Java loses every POST response'() {
		given:
			server.stubFor(post(urlEqualTo('/order')).willReturn(aResponse().withFault(EMPTY_RESPONSE)))
			def waits = []
			def upload = new Post(url: target, body: payload, proxy: Proxy.NO_PROXY, readTimeout: 2500)

		when:
			new Retry(upload, new FullRetry(), 2, { n, max -> waits << n }).connect()

		then:
			def failure = thrown(RuntimeException)
			failure.cause instanceof IOException
			waits == [1]
			server.verify(2, postRequestedFor(urlEqualTo('/order')).withRequestBody(binaryEqualTo(payload)))
	}

	def 'PUT can follow a method-preserving redirect unless the caller restricts replay'() {
		given:
			server.stubFor(put(urlEqualTo('/order')).willReturn(
				aResponse().withStatus(307).withHeader('Location', '/destination')))
			server.stubFor(put(urlEqualTo('/destination')).willReturn(ok()))
			def upload = new Put(url: target, body: payload, proxy: Proxy.NO_PROXY)

		expect:
			new Redirections(upload, policy).connect().code() == status
			server.verify(1, putRequestedFor(urlEqualTo('/order')))
			server.verify(count, putRequestedFor(urlEqualTo('/destination')).withRequestBody(binaryEqualTo(payload)))

		where:
			policy                | status | count
			new AutomaticRetry()  | 200    | 1
			new BeforeSendRetry() | 307    | 0
	}

	def 'BeforeSendRetry prevents a second PUT after a lost response'() {
		given:
			server.stubFor(put(urlEqualTo('/order')).willReturn(aResponse().withFault(EMPTY_RESPONSE)))
			def upload = new Put(url: target, body: payload, proxy: Proxy.NO_PROXY)

		when:
			new Retry(upload, new BeforeSendRetry(), 3, { n, max -> assert false }).connect()

		then:
			thrown(IOException)
			server.verify(1, putRequestedFor(urlEqualTo('/order')))
	}
}
