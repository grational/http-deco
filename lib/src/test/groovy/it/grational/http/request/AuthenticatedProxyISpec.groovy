package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.BasicCredentials
import groovy.json.JsonSlurper
import it.grational.proxy.EnvProxy
import it.grational.proxy.HttpAuthProxy
import it.grational.test.AuthenticatedProxy
import it.grational.test.ProxyProbe
import spock.lang.Specification
import spock.lang.TempDir

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import static java.util.concurrent.TimeUnit.SECONDS

class AuthenticatedProxyISpec extends Specification {

	private static final boolean JAVA_8 = System.getProperty('java.specification.version') == '1.8'

	@TempDir File directory

	def 'GET over #protocol respects the proxy and origin authentication settings (#mode)'() {
		given:
			def config = options().bindAddress('127.0.0.1').dynamicPort()
			def store = new File(directory, 'origin.p12')
			if (protocol == 'https') {
				createCertificate(store)
				config.dynamicHttpsPort().keystorePath(store.path).keystoreType('PKCS12')
					.keystorePassword('password').keyManagerPassword('password')
			}
			def origin = new WireMockServer(config)
			origin.start()
			origin.stubFor(get(urlEqualTo('/private')).willReturn(ok('from origin')))
			def expected = 'Basic ' + 'proxy-user:proxy-pass'.bytes.encodeBase64()
			def securePort = protocol == 'https' ? origin.httpsPort() : -1
			def proxy = new AuthenticatedProxy(origin.port(), securePort, expected)
			def port = protocol == 'https' ? securePort : origin.port()

		when:
			def client = probe(proxy.port(), "${protocol}://127.0.0.1:${port}/private", store, mode)

		then:
			client.waitFor(20, SECONDS)
			client.exitValue() == 0
			if (mode != 'direct' && JAVA_8) {
				assert proxy.attempts.empty
				assert origin.allServeEvents.empty
			} else if (mode == 'blocked') {
				assert proxy.attempts == ['CONNECT challenge']
				assert origin.allServeEvents.empty
			} else {
				assert proxy.attempts == (mode == 'direct' ? [] : ["$method challenge", "$method accepted"])
				origin.verify(1, getRequestedFor(urlEqualTo('/private'))
					.withBasicAuth(new BasicCredentials('origin-user', 'origin-pass'))
					.withHeader('Proxy-Authorization', absent()))
				assert origin.allServeEvents.size() == 1
			}

		cleanup:
			client?.destroyForcibly()
			proxy?.close()
			origin?.stop()

		where:
			protocol | mode      | method
			'http'   | 'proxy'   | 'GET'
			'https'  | 'proxy'   | 'CONNECT'
			'https'  | 'blocked' | 'CONNECT'
			'https'  | 'direct'  | null
	}

	def 'concurrent requests to the same proxy keep separate credentials and the application authenticator'() {
		given:
			def previous = JAVA_8 ? null : Authenticator.getDefault()
			def application = new Authenticator() {
				@Override
				protected PasswordAuthentication getPasswordAuthentication() {
					throw new AssertionError('The proxy must not consult the application authenticator')
				}
			}
			if (!JAVA_8)
				Authenticator.setDefault(application)
			def origin = new WireMockServer(options().bindAddress('127.0.0.1').dynamicPort())
			origin.start()
			origin.stubFor(get(anyUrl()).willReturn(ok('from origin')))
			def both = new CountDownLatch(2)
			def proxy = new AuthenticatedProxy(origin.port(), -1, { String path ->
				// Neither challenge can complete before both requests reach the proxy.
				both.countDown()
				assert both.await(5, SECONDS)
				'Basic ' + (path.substring(1) + ':password').bytes.encodeBase64()
			})
			def routes = [
				alice: new HttpAuthProxy(host: '127.0.0.1', port: proxy.port(), username: 'alice', password: 'password'),
				bob: new EnvProxy("http://bob:password@127.0.0.1:${proxy.port()}").proxy()
			]
			def pool = Executors.newFixedThreadPool(2)

		when:
			def calls = routes.collect { user, route ->
				def request = new Get(
					url: new URI("http://127.0.0.1:${origin.port()}/$user").toURL(),
					proxy: route, connectTimeout: 5000, readTimeout: 10000
				)
				pool.submit({
					try {
						request.connect().text()
					} catch (UnsupportedOperationException ex) {
						ex.message
					}
				} as Callable)
			}
			def results = calls.collect { it.get(15, SECONDS) }

		then:
			if (JAVA_8) {
				assert results.every { it.contains('Java 9') }
				assert proxy.attempts.empty
				assert origin.allServeEvents.empty
			} else {
				assert results == ['from origin', 'from origin']
				assert proxy.attempts.count('GET challenge') == 2
				assert proxy.attempts.count('GET accepted') == 2
				assert proxy.attempts.size() == 4
				assert Authenticator.getDefault().is(application)
				routes.keySet().each { user ->
					origin.verify(1, getRequestedFor(urlEqualTo('/' + user))
						.withHeader('Proxy-Authorization', absent()))
				}
			}

		cleanup:
			if (!JAVA_8)
				Authenticator.setDefault(previous)
			pool?.shutdownNow()
			proxy?.close()
			origin?.stop()
	}

	private static void createCertificate(File store) {
		def process = new ProcessBuilder(
			new File(System.getProperty('java.home'), 'bin/keytool').path,
			'-genkeypair', '-keyalg', 'RSA', '-keysize', '2048', '-dname', 'CN=localhost',
			'-ext', 'SAN=IP:127.0.0.1', '-validity', '1', '-keystore', store.path,
			'-storetype', 'PKCS12', '-storepass', 'password', '-keypass', 'password'
		).inheritIO().start()
		try {
			assert process.waitFor(20, SECONDS)
			assert process.exitValue() == 0
		} finally {
			process.destroyForcibly()
		}
	}

	private static Process probe(int port, String url, File store, String mode) {
		def classpath = [ProxyProbe, Get, GroovySystem, JsonSlurper].collect {
			new File(it.protectionDomain.codeSource.location.toURI()).path
		}.join(File.pathSeparator)
		def command = [new File(System.getProperty('java.home'), 'bin/java').path]
		if (store.exists())
			command.addAll(['-Djavax.net.ssl.trustStore=' + store.path,
				'-Djavax.net.ssl.trustStoreType=PKCS12', '-Djavax.net.ssl.trustStorePassword=password'])
		if (mode == 'proxy' && store.exists())
			command.add('-Djdk.http.auth.tunneling.disabledSchemes=')
		if (mode == 'blocked')
			command.add('-Djdk.http.auth.tunneling.disabledSchemes=Basic')
		command.addAll(['-cp', classpath, ProxyProbe.name, port.toString(), url, mode])
		new ProcessBuilder(command).inheritIO().start()
	}
}
