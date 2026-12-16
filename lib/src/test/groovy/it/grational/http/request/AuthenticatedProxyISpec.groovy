package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.BasicCredentials
import groovy.json.JsonSlurper
import it.grational.test.AuthenticatedProxy
import it.grational.test.ProxyProbe
import spock.lang.Specification
import spock.lang.TempDir

import java.util.concurrent.CountDownLatch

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
			if (mode == 'blocked') {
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
			protocol | mode          | method
			'http'   | 'proxy'       | 'GET'
			'http'   | 'environment' | 'GET'
			'https'  | 'proxy'       | 'CONNECT'
			'https'  | 'environment' | 'CONNECT'
			'https'  | 'blocked'     | 'CONNECT'
			'https'  | 'direct'      | null
	}

	def 'concurrent requests to one proxy use #identities'() {
		given:
			def origin = new WireMockServer(options().bindAddress('127.0.0.1').dynamicPort())
			origin.start()
			origin.stubFor(get(anyUrl()).willReturn(ok('from origin')))
			def both = new CountDownLatch(2)
			def proxy = new AuthenticatedProxy(origin.port(), -1, { String path ->
				// Neither challenge can complete before both requests reach the proxy.
				both.countDown()
				assert both.await(5, SECONDS)
				def user = path == '/first' ? 'proxy-user' : secondUser
				'Basic ' + (user + ':proxy-pass').bytes.encodeBase64()
			})

		when:
			def client = probe(proxy.port(), "http://127.0.0.1:${origin.port()}", null, 'concurrent', secondUser)

		then:
			client.waitFor(25, SECONDS)
			client.exitValue() == 0
			proxy.attempts.count('GET challenge') == 2
			proxy.attempts.count('GET accepted') == 2
			proxy.attempts.size() == 4
			origin.allServeEvents.size() == 2
			['/first', '/second'].each { path ->
				origin.verify(1, getRequestedFor(urlEqualTo(path))
					.withBasicAuth(new BasicCredentials('origin-user', 'origin-pass'))
					.withHeader('Proxy-Authorization', absent()))
			}

		cleanup:
			client?.destroyForcibly()
			proxy?.close()
			origin?.stop()

		where:
			secondUser << (JAVA_8 ? ['proxy-user'] : ['proxy-user', 'other-user'])
			identities = secondUser == 'proxy-user' ? 'the same credentials' : 'different credentials'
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

	private static Process probe(int port, String url, File store, String mode, String user = 'proxy-user') {
		def classpath = [ProxyProbe, Get, GroovySystem, JsonSlurper].collect {
			new File(it.protectionDomain.codeSource.location.toURI()).path
		}.join(File.pathSeparator)
		def command = [new File(System.getProperty('java.home'), 'bin/java').path]
		if (store?.exists())
			command.addAll(['-Djavax.net.ssl.trustStore=' + store.path,
				'-Djavax.net.ssl.trustStoreType=PKCS12', '-Djavax.net.ssl.trustStorePassword=password'])
		if (mode in ['proxy', 'environment'] && store?.exists())
			command.add('-Djdk.http.auth.tunneling.disabledSchemes=')
		if (mode == 'blocked')
			command.add('-Djdk.http.auth.tunneling.disabledSchemes=Basic')
		command.addAll(['-cp', classpath, ProxyProbe.name, port.toString(), url, mode])
		def builder = new ProcessBuilder(command).inheritIO()
		if (mode in ['environment', 'concurrent']) {
			def env = builder.environment()
			env.remove('no_proxy')
			env.put(new URI(url).scheme + '_proxy', "http://${user}:proxy-pass@127.0.0.1:${port}".toString())
		}
		builder.start()
	}
}
