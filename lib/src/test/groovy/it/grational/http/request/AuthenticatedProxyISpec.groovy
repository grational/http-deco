package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.BasicCredentials
import groovy.json.JsonSlurper
import it.grational.test.AuthenticatedProxy
import it.grational.test.ProxyProbe
import spock.lang.Specification
import spock.lang.TempDir

import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import static java.util.concurrent.TimeUnit.SECONDS

class AuthenticatedProxyISpec extends Specification {

	@TempDir File directory

	def 'GET over #protocol authenticates the proxy and origin separately'() {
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
			def client = probe(proxy.port(), "${protocol}://127.0.0.1:${port}/private", store)

		then:
			client.waitFor(20, SECONDS)
			client.exitValue() == 0
			proxy.attempts == ["$method challenge", "$method accepted"]
			origin.verify(1, getRequestedFor(urlEqualTo('/private'))
				.withBasicAuth(new BasicCredentials('origin-user', 'origin-pass'))
				.withHeader('Proxy-Authorization', absent()))
			origin.allServeEvents.size() == 1

		cleanup:
			client?.destroyForcibly()
			proxy?.close()
			origin?.stop()

		where:
			protocol | method
			'http'   | 'GET'
			'https'  | 'CONNECT'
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

	private static Process probe(int port, String url, File store) {
		def classpath = [ProxyProbe, Get, GroovySystem, JsonSlurper].collect {
			new File(it.protectionDomain.codeSource.location.toURI()).path
		}.join(File.pathSeparator)
		def command = [new File(System.getProperty('java.home'), 'bin/java').path]
		if (store.exists())
			command.addAll(['-Djavax.net.ssl.trustStore=' + store.path,
				'-Djavax.net.ssl.trustStoreType=PKCS12', '-Djavax.net.ssl.trustStorePassword=password'])
		command.addAll(['-cp', classpath, ProxyProbe.name, port.toString(), url])
		new ProcessBuilder(command).inheritIO().start()
	}
}
