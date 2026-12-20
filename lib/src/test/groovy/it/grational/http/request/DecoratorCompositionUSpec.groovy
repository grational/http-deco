package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import it.grational.cache.CacheContainer
import spock.lang.Specification

import java.time.Duration

import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED

class DecoratorCompositionUSpec extends Specification {
	private final WireMockServer server = new WireMockServer(options().bindAddress('127.0.0.1').dynamicPort())
	private URL target

	def setup() {
		server.start()
		target = new URI(server.baseUrl() + '/order').toURL()
	}

	def cleanup() {
		server.stop()
	}

	def 'fluent configuration preserves the policy, signer and redirect limit'() {
		given:
			server.stubFor(post(urlEqualTo('/order')).inScenario('signed')
				.whenScenarioStateIs(STARTED).willReturn(aResponse().withStatus(503)).willSetStateTo('ready'))
			server.stubFor(post(urlEqualTo('/order')).inScenario('signed').whenScenarioStateIs('ready')
				.willReturn(aResponse().withStatus(303).withHeader('Location', '/elsewhere')))
			def upload = new Post(url: target, body: 'data', proxy: Proxy.NO_PROXY)
			def signed = new AwsSignV4(upload, 's3', 'eu-west-1', 'test-key', 'test-secret')
			def request = new Redirections(new Retry(signed, new FullRetry(), 2, { n, max -> }), 0)

		when:
			def reply = request.withCookie('test', 'value').withParameter('readTimeout', 2000)
				.withHeader('Idempotency-Key', 'order-42').connect()

		then:
			reply.code() == 303
			server.verify(2, postRequestedFor(urlEqualTo('/order'))
				.withHeader('Idempotency-Key', equalTo('order-42'))
				.withHeader('Authorization', containing('AWS4-HMAC-SHA256')))
			server.verify(0, anyRequestedFor(urlEqualTo('/elsewhere')))
	}

	def 'an unrelated connection failure after a successful POST cannot replay that POST'() {
		given:
			server.stubFor(post(urlEqualTo('/order')).willReturn(ok('created')))
			def storage = Mock(CacheContainer) {
				valid(_) >> false
				content() >> '200\ncreated'
			}
			def upload = new Post(url: target, body: 'data', proxy: Proxy.NO_PROXY)
			def cached = new Cache(upload, storage, Duration.ofMinutes(1), {
				throw new BeforeSendException(new ConnectException('other service unavailable'))
			})

		when:
			new Retry(cached, 2, { n, max -> }).connect()

		then:
			thrown(ConnectException)
			server.verify(1, postRequestedFor(urlEqualTo('/order')))
	}

	def 'a cache inside Redirections cannot turn a 303 into a cached response without Location'() {
		given:
			server.stubFor(post(urlEqualTo('/order')).willReturn(
				aResponse().withStatus(303).withHeader('Location', '/result')))
			server.stubFor(get(urlEqualTo('/result')).willReturn(ok('done')))
			String stored
			def storage = Mock(CacheContainer) {
				valid(_) >> { stored != null }
				write(_) >> { String value -> stored = value }
				content() >> { stored }
			}
			def upload = new Post(url: target, body: 'data', proxy: Proxy.NO_PROXY)
			def request = new Redirections(new Cache(upload, storage, Duration.ofMinutes(1)))

		when:
			def reply = request.connect()

		then:
			reply.code() == 200
			reply.text() == 'done'
			server.verify(1, postRequestedFor(urlEqualTo('/order')))
			server.verify(1, getRequestedFor(urlEqualTo('/result')))
			CachedResponse.decode(stored).text() == 'done'
	}

	def 'signing #order wraps the actual attempt and the new resource after a 303'() {
		given:
			server.stubFor(post('/order').inScenario('signed retry').whenScenarioStateIs(STARTED)
				.willReturn(aResponse().withStatus(503)).willSetStateTo('ready'))
			server.stubFor(post('/order').inScenario('signed retry').whenScenarioStateIs('ready')
				.willReturn(aResponse().withStatus(303).withHeader('Location', '/result')))
			server.stubFor(get('/result').willReturn(ok('done').withHeader('X-Result', '42')))
			def upload = new JsonPost(url: target, map: [id: 42], proxy: Proxy.NO_PROXY)
			String stored
			def storage = Mock(CacheContainer) {
				valid(_) >> { stored != null }
				write(_) >> { String value -> stored = value }
				content() >> { stored }
			}
			def sign = { req -> new AwsSignV4(req, 's3', 'eu-west-1', 'key', 'secret', '', null, '20240101T000000Z') }
			def retry = { req -> new Retry(req, new FullRetry(), 2, { n, max -> }) }
			def cache = { req -> new Cache(req, storage, Duration.ofMinutes(1)) }
			def redirect = { req -> new Redirections(req) }
			def wrap = [S: sign, R: retry, C: cache, D: redirect]
			def operation = order.toList().inject(upload) { request, decorator -> wrap[decorator](request) }

		when:
			def response = operation.connect()
			def hit = operation.connect()
		then:
			response.text() == 'done'
			hit.header('x-result') == '42'
			server.verify(2, postRequestedFor(urlEqualTo('/order'))
				.withHeader('Authorization', containing('SignedHeaders=content-type;host;x-amz-content-sha256;x-amz-date')))
			server.verify(1, getRequestedFor(urlEqualTo('/result'))
				.withHeader('Content-Type', absent())
				.withHeader('X-Amz-Content-Sha256', equalTo(new byte[0].digest('SHA-256')))
				.withHeader('Authorization', containing('SignedHeaders=host;x-amz-content-sha256;x-amz-date')))
			upload.prepare().headers().keySet() == ['Content-Type'] as Set
			upload.prepare().method() == 'POST'
			upload.prepare().url().path == '/order'
		where:
			order << ['SRDC', 'RDCS', 'DRSC', 'CSDR', 'RCDS', 'DSCR']
	}

	def 'a signed redirect cannot send credentials to a second origin, signer outside = #outside'() {
		given:
			def other = new WireMockServer(options().bindAddress('127.0.0.1').dynamicPort())
			other.start()
			server.stubFor(get('/order').willReturn(aResponse().withStatus(302)
				.withHeader('Location', other.baseUrl() + '/elsewhere')))
			def request = new Get(url: target, proxy: Proxy.NO_PROXY)
			def sign = { req -> new AwsSignV4(req, 's3', 'eu-west-1', 'key', 'secret') }
			def operation = outside ? sign(new Redirections(request)) : new Redirections(sign(request))
		expect:
			operation.connect().code() == 302
			other.allServeEvents.empty
		cleanup:
			other.stop()
		where:
			outside << [true, false]
	}
}
