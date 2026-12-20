package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import it.grational.cache.CacheContainer
import spock.lang.Specification
import java.time.Duration
import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options

class CacheFidelityUSpec extends Specification {
	private String stored
	private CacheContainer storage = Mock() {
		valid(_) >> { stored != null }
		write(_) >> { String value -> stored = value }
		content() >> { stored }
	}

	def 'cached status #status preserves every octet, response metadata and error behavior'() {
		given:
			def server = new WireMockServer(options().bindAddress('127.0.0.1').dynamicPort())
			server.start()
			byte[] data = ((0..255) + [13, 10, 0, 10]) as byte[]
			server.stubFor(get('/data').willReturn(aResponse().withStatus(status).withBody(data)
				.withHeader('X-Value', 'exact').withHeader('Set-Cookie', 'a=1', 'b=2')))
			def url = server.baseUrl() + '/data'
			def request = new Cache(new Get(url: url, proxy: Proxy.NO_PROXY).withBasicAuth('usr','private'),
				storage, Duration.ofMinutes(1), {}, false, true)

		when:
			def first = request.connect()
			first.bytes(false)[0] = 12
			def hit = request.connect()

		then:
			[first, hit].every {
				it.code() == status && it.error() == (status >= 400) && it.url().toString() == url &&
					it.bytes(false) == data && it.header('x-vAluE') == 'exact' && it.header('unknown') == null &&
					it.cookie('a').value == '1' && it.cookie('b').value == '2'
			}
			first.bytes(false) == data
			first.headers()['X-Value'] == ['exact']
			!stored.contains('private')
			server.verify(1, getRequestedFor(urlEqualTo('/data')))

		cleanup:
			server.stop()

		where:
			status << [200, 404, 503]
	}

	def 'read old cache entries including final newlines and error indicators'() {
		given:
			stored = '500\nproblem\r\n'
			def response = new Cache(Mock(HttpRequest), storage, Duration.ofMinutes(1)).connect()

		expect:
			response.error()
			response.text(false) == 'problem\r\n'
			response.header('Content-Type') == null
			response.cookie('unknown') == null

		when:
			response.bytes()
		then:
			thrown(IOException)
	}
}
