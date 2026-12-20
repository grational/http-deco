package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.BasicCredentials
import it.grational.proxy.HttpAuthProxy
import it.grational.proxy.HttpProxy
import it.grational.proxy.ProxyAuthentication
import it.grational.test.AuthenticatedProxy
import spock.lang.Specification
import spock.lang.Shared
import spock.lang.TempDir
import static java.util.concurrent.TimeUnit.SECONDS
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

	def 'the explicit modern transport honors the exchange timeout without retrying POST'() {
		given:
			server.stubFor(post('/order').willReturn(ok('late').withFixedDelay(2000)))
			def upload = new Post(url: target, proxy: Proxy.NO_PROXY, transport: new HttpClientTransport(),
				readTimeout: 500, body: data)
		when:
			new Retry(upload).connect()
		then:
			def failure = thrown(IOException)
			failure.class.simpleName == 'HttpTimeoutException'
			server.verify(1, postRequestedFor(urlEqualTo('/order')))
	}

	private static class ChallengeProxy extends HttpProxy implements ProxyAuthentication {
		ChallengeProxy(int port) { super([host: '127.0.0.1', port: port]) }
		Authenticator authenticator() { throw new AssertionError('No challenge expected') }
	}

	def 'a challenge-only proxy cannot silently drop origin authentication'() {
		given:
			def proxy = new AuthenticatedProxy(server.port(), -1, 'not used')
			def route = new ChallengeProxy(proxy.port())
			def upload = new Patch(url: 'https://127.0.0.1/order', proxy: route, body: data)
		when:
			upload.withBasicAuth('origin', 'pass').connect()
		then:
			def failure = thrown(UnsupportedOperationException)
			failure.message.contains('CONNECT')
			proxy.attempts.empty
		cleanup:
			proxy?.close()
	}

	def 'a method-preserving redirect needs permission to replay PATCH'() {
		given:
			server.stubFor(patch(urlEqualTo('/order')).willReturn(
				aResponse().withStatus(307).withHeader('Location', '/destination')))
			server.stubFor(patch(urlEqualTo('/destination')).willReturn(ok('done')))
			def upload = new Patch(url: target, body: data, proxy: Proxy.NO_PROXY)
		expect:
			new Redirections(upload, new FullRetry()).connect().text() == 'done'
			server.verify(1, patchRequestedFor(urlEqualTo('/order')).withRequestBody(binaryEqualTo(data)))
			server.verify(1, patchRequestedFor(urlEqualTo('/destination')).withRequestBody(binaryEqualTo(data)))
	}

	@Shared @TempDir File directory
	@Shared File store

	def setupSpec() {
		store = new File(directory, 'origin.p12')
		AuthenticatedProxyISpec.createCertificate(store)
	}

	def 'HTTPS isolates proxy and origin credentials without implicit replay (#mode)'() {
		given:
			def origin = new WireMockServer(options().bindAddress('127.0.0.1').dynamicPort()
				.dynamicHttpsPort().keystorePath(store.path).keystoreType('PKCS12')
				.keystorePassword('password').keyManagerPassword('password'))
			origin.start()
			def replies = [
				denied: aResponse().withStatus(401).withHeader('WWW-Authenticate', 'Basic realm="origin"'),
				busy: aResponse().withStatus(503),
				lost: aResponse().withFault(EMPTY_RESPONSE),
				redirect: aResponse().withStatus(303).withHeader('Location', '/result'),
				preserve: aResponse().withStatus(307).withHeader('Location', '/result')
			]
			origin.stubFor(any(urlEqualTo('/private')).willReturn(replies[mode] ?: ok('from origin')))
			origin.stubFor(get('/result').willReturn(ok('from origin')))
			def expected = 'Basic ' + 'proxy-user:proxy-pass'.bytes.encodeBase64()
			def proxy = new AuthenticatedProxy(origin.port(), origin.httpsPort(), mode == 'rejected' ? 'different' : expected)
			def address = "https://127.0.0.1:${origin.httpsPort()}/private"
		when:
			def child = AuthenticatedProxyISpec.probe(proxy.port(), address, store, 'modern-' + mode)
		then:
			child.waitFor(20, SECONDS)
			child.exitValue() == 0
			proxy.attempts == attempts
			origin.allServeEvents.size() == deliveries
			if (deliveries) {
				def auth = mode == 'bearer' ? 'Bearer origin-token' : 'Basic ' + 'origin-user:origin-pass'.bytes.encodeBase64()
				def sent = mode == 'post' ? postRequestedFor(urlEqualTo('/private')) : patchRequestedFor(urlEqualTo('/private'))
				origin.verify(1, sent.withRequestBody(binaryEqualTo([0, -1, 42] as byte[])))
				if (mode == 'redirect') origin.verify(1, getRequestedFor(urlEqualTo('/result')))
				origin.allServeEvents.each { event ->
					def headers = event.request.headers
					assert !headers.getHeader('Proxy-Authorization').isPresent()
					def authorization = headers.getHeader('Authorization')
					if (mode == 'proxy')
						assert !authorization.isPresent()
					else
						assert authorization.values() == [auth]
				}
			}
		cleanup:
			child?.destroyForcibly()
			proxy?.close()
			origin?.stop()
		where:
			mode          | attempts                                 | deliveries
			'proxy'       | ['CONNECT accepted']                     | 1
			'basic'       | ['CONNECT accepted']                     | 1
			'bearer'      | ['CONNECT accepted']                     | 1
			'post'        | ['CONNECT accepted']                     | 1
			'environment' | ['CONNECT accepted']                     | 1
			'blocked'     | ['CONNECT challenge']                    | 0
			'rejected'    | ['CONNECT rejected']                     | 0
			'denied'      | ['CONNECT accepted']                     | 1
			'busy'        | ['CONNECT accepted']                     | 1
			'lost'        | ['CONNECT accepted']                     | 1
			'preserve'    | ['CONNECT accepted']                     | 1
			'redirect'    | ['CONNECT accepted', 'CONNECT accepted'] | 2
			'direct'      | []                                       | 1
			'excluded'    | []                                       | 1
	}
}
