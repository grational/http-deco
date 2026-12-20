package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.BasicCredentials
import it.grational.proxy.HttpAuthProxy
import it.grational.test.AuthenticatedProxy
import spock.lang.Specification
import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import static com.github.tomakehurst.wiremock.http.Fault.EMPTY_RESPONSE
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED

class ModernTransportISpec extends Specification {
	private final WireMockServer server = new WireMockServer(options().bindAddress('127.0.0.1').dynamicPort())
	private URL target
	private final byte[] data = [0, -1, 42, 13, 10]

	def setup() {
		server.start()
		target = new URI(server.baseUrl() + '/order').toURL()
	}

	def cleanup() {
		server.stop()
	}

	def 'a real JSON PATCH supports signed manual redirects and the new resource is a GET'() {
		given:
			server.stubFor(patch(urlEqualTo('/order')).willReturn(aResponse().withStatus(303).withHeader('Location', '/result')))
			server.stubFor(get('/result').willReturn(okJson('{"value":42}')))
			def upload = new JsonPatch(url: target, map: [id: 42], proxy: Proxy.NO_PROXY)
			def request = new AwsSignV4(new Redirections(upload), 's3', 'eu-west-1', 'key', 'secret')
		expect:
			request.connect().jsonObject(Map).value == 42
			server.verify(1, patchRequestedFor(urlEqualTo('/order')).withRequestBody(equalToJson('{"id":42}'))
				.withHeader('Content-Type', containing('application/json')).withHeader('Authorization', containing('AWS4')))
			server.verify(1, getRequestedFor(urlEqualTo('/result')).withHeader('Content-Type', absent())
				.withHeader('Authorization', containing('AWS4')))
	}

	def 'no implicit resend on #status for #verb'() {
		given:
			server.stubFor(any(anyUrl()).willReturn(status == 0 ? aResponse().withFault(EMPTY_RESPONSE) :
				aResponse().withStatus(status).withHeader('Location', '/other').withBody(data)))
			def request = verb == 'POST' ? new Post(url: target, body: data) : new Patch(url: target, body: data)
			request.withParameter('proxy', Proxy.NO_PROXY).withParameter('transport', new HttpClientTransport())
		when:
			def result
			try {
				result = new Redirections(new Retry(request, 2, { a, b -> assert false })).connect()
			} catch (IOException failure) {
				assert status == 0
			}
		then:
			if (status) {
				assert result.code() == status
				assert result.error() == (status >= 400)
				assert result.bytes(false) == data
				if (status >= 400) assert result.exception() instanceof IOException
			} else {
				assert result == null
			}
			server.allServeEvents.size() == 1
		where:
			[verb, status] << [['POST', 'PATCH'], [0, 307, 308, 401, 503]].combinations()
	}

	def 'FullRetry alone grants a second PATCH attempt after a 503'() {
		given:
			server.stubFor(patch(urlEqualTo('/order')).inScenario('again').whenScenarioStateIs(STARTED)
				.willReturn(aResponse().withStatus(503)).willSetStateTo('ready'))
			server.stubFor(patch(urlEqualTo('/order')).inScenario('again').whenScenarioStateIs('ready').willReturn(ok('done')))
			def request = new Patch(url: target, proxy: Proxy.NO_PROXY, body: data)
		expect:
			new Retry(request, new FullRetry(), 2, { n, max -> }).connect().text() == 'done'
			server.verify(2, patchRequestedFor(urlEqualTo('/order')).withRequestBody(binaryEqualTo(data)))
	}

	def 'a plain authenticated proxy receives its own credentials just once for PATCH'() {
		given:
			server.stubFor(patch(urlEqualTo('/order')).willReturn(ok('done')))
			def proxy = new AuthenticatedProxy(server.port(), -1, 'Basic ' + 'proxy:pass'.bytes.encodeBase64())
			def route = new HttpAuthProxy(host: '127.0.0.1', port: proxy.port(), username: 'proxy', password: 'pass')
			def request = new Patch(url: target, body: data, proxy: route).withBasicAuth('origin', 'pass')
		expect:
			request.connect().text() == 'done'
			proxy.attempts == ['PATCH accepted']
			server.verify(1, patchRequestedFor(urlEqualTo('/order')).withRequestBody(binaryEqualTo(data))
				.withBasicAuth(new BasicCredentials('origin', 'pass')).withHeader('Proxy-Authorization', absent()))
		cleanup:
			proxy?.close()
	}
}
