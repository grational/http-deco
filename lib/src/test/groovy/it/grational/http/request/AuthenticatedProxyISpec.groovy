package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.BasicCredentials
import groovy.json.JsonSlurper
import it.grational.test.AuthenticatedProxy
import it.grational.test.ProxyProbe
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

import java.util.concurrent.CountDownLatch

import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import static java.util.concurrent.TimeUnit.SECONDS

class AuthenticatedProxyISpec extends Specification {

	@Shared @TempDir File directory
	@Shared File certificate

	def setupSpec() {
		certificate = new File(directory, 'origin.p12')
		createCertificate(certificate)
	}

	def '#verb over #protocol respects the proxy and origin authentication settings (#mode)'() {
		given:
			def config = options().bindAddress('127.0.0.1').dynamicPort()
			def store = protocol == 'https' ? certificate : null
			if (store) {
				config.dynamicHttpsPort().keystorePath(store.path).keystoreType('PKCS12')
					.keystorePassword('password').keyManagerPassword('password')
			}
			def origin = new WireMockServer(config)
			origin.start()
			origin.stubFor(any(urlEqualTo('/private')).willReturn(ok('from origin')))
			origin.stubFor(post(urlEqualTo('/private')).willReturn(mode == 'redirect'
				? aResponse().withStatus(303).withHeader('Location', '/result').withHeader('Connection', 'close') : ok('from origin')))
			origin.stubFor(get(urlEqualTo('/result')).willReturn(ok('from origin')))
			def expected = 'Basic ' + 'proxy-user:proxy-pass'.bytes.encodeBase64()
			if (mode == 'wrong')
				expected = 'different credentials'
			def securePort = protocol == 'https' ? origin.httpsPort() : -1
			def proxy = new AuthenticatedProxy(origin.port(), securePort, expected)
			def port = protocol == 'https' ? securePort : origin.port()

		when:
			def scenario = verb == 'GET' ? mode : verb.toLowerCase(Locale.ROOT) + '-' + mode
			def client = probe(proxy.port(), "${protocol}://127.0.0.1:${port}/private", store, scenario)

		then:
			client.waitFor(20, SECONDS)
			client.exitValue() == 0
			proxy.attempts == attempts
			if (mode in ['blocked', 'wrong', 'disabled']) {
				assert origin.allServeEvents.empty
			} else {
				def original = origin.allServeEvents.find { it.request.url == '/private' }
				assert original.request.method.name == verb
				def sent = anyRequestedFor(urlEqualTo('/private'))
				if (verb in ['POST', 'PUT'])
					sent.withRequestBody(binaryEqualTo([0, -1, 42] as byte[]))
				origin.verify(1, sent.withBasicAuth(new BasicCredentials('origin-user', 'origin-pass'))
					.withHeader('Proxy-Authorization', absent()))
				if (mode == 'redirect')
					origin.verify(1, getRequestedFor(urlEqualTo('/result'))
						.withBasicAuth(new BasicCredentials('origin-user', 'origin-pass'))
						.withHeader('Proxy-Authorization', absent()))
				assert origin.allServeEvents.size() == (mode == 'redirect' ? 2 : 1)
			}

		cleanup:
			client?.destroyForcibly()
			proxy?.close()
			origin?.stop()

		where:
			verb     | protocol | mode          | attempts
			'GET'    | 'http'   | 'proxy'       | ['GET accepted']
			'GET'    | 'http'   | 'environment' | ['GET accepted']
			'GET'    | 'http'   | 'direct'      | []
			'GET'    | 'http'   | 'excluded'    | []
			'HEAD'   | 'http'   | 'proxy'       | ['HEAD accepted']
			'PUT'    | 'http'   | 'proxy'       | ['PUT accepted']
			'DELETE' | 'http'   | 'proxy'       | ['DELETE accepted']
			'GET'    | 'https'  | 'proxy'       | ['CONNECT challenge', 'CONNECT accepted']
			'GET'    | 'https'  | 'environment' | ['CONNECT challenge', 'CONNECT accepted']
			'GET'    | 'https'  | 'blocked'     | ['CONNECT challenge']
			'GET'    | 'https'  | 'direct'      | []
			'POST'   | 'http'   | 'proxy'       | ['POST accepted']
			'POST'   | 'http'   | 'environment' | ['POST accepted']
			'POST'   | 'http'   | 'excluded'    | []
			'POST'   | 'http'   | 'direct'      | []
			'POST'   | 'http'   | 'wrong'       | ['POST rejected']
			'POST'   | 'http'   | 'disabled'    | ['POST challenge']
			'POST'   | 'http'   | 'redirect'    | ['POST accepted', 'GET accepted']
			'POST'   | 'https'  | 'proxy'       | ['CONNECT challenge', 'CONNECT accepted']
			'POST'   | 'https'  | 'direct'      | []
			'POST'   | 'https'  | 'excluded'    | []
			'POST'   | 'https'  | 'redirect'    | ['CONNECT challenge', 'CONNECT accepted', 'CONNECT accepted']
			'POST'   | 'https'  | 'blocked'     | ['CONNECT challenge']
	}

	def 'concurrent #verb requests to one proxy use #identities'() {
		given:
			def origin = new WireMockServer(options().bindAddress('127.0.0.1').dynamicPort())
			origin.start()
			origin.stubFor(any(anyUrl()).willReturn(ok('from origin')))
			def both = new CountDownLatch(2)
			def proxy = new AuthenticatedProxy(origin.port(), -1, { String path ->
				// Neither request can complete before both requests reach the proxy.
				both.countDown()
				assert both.await(5, SECONDS)
				def user = path == '/first' ? 'proxy-user' : secondUser
				'Basic ' + (user + ':proxy-pass').bytes.encodeBase64()
			})

		when:
			def client = probe(proxy.port(), "http://127.0.0.1:${origin.port()}", null,
				verb == 'POST' ? 'post-concurrent' : 'concurrent', secondUser)

		then:
			client.waitFor(25, SECONDS)
			client.exitValue() == 0
			proxy.attempts.count('GET challenge') == 0
			proxy.attempts.count(verb + ' accepted') == 2
			proxy.attempts.size() == 2
			origin.allServeEvents.size() == 2
			['/first', '/second'].each { path ->
				origin.verify(1, anyRequestedFor(urlEqualTo(path))
					.withBasicAuth(new BasicCredentials('origin-user', 'origin-pass'))
					.withHeader('Proxy-Authorization', absent()))
			}

		cleanup:
			client?.destroyForcibly()
			proxy?.close()
			origin?.stop()

		where:
			[verb, secondUser] << [['GET', 'proxy-user'], ['POST', 'other-user'], ['GET', 'other-user']]
			identities = secondUser == 'proxy-user' ? 'the same credentials' : 'different credentials'
	}

	static void createCertificate(File store) {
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

	static Process probe(int port, String url, File store, String mode, String user = 'proxy-user') {
		def classpath = [ProxyProbe, Get, GroovySystem, JsonSlurper].collect {
			new File(it.protectionDomain.codeSource.location.toURI()).path
		}.join(File.pathSeparator)
		def command = [new File(System.getProperty('java.home'), 'bin/java').path]
		if (store?.exists())
			command.addAll(['-Djavax.net.ssl.trustStore=' + store.path,
				'-Djavax.net.ssl.trustStoreType=PKCS12', '-Djavax.net.ssl.trustStorePassword=password'])
		String route = mode.replaceFirst('^(post|head|put|delete|modern)-', '')
		// The cleartext and tunnel policies are independent.
		if (route == 'disabled' || mode == 'modern-basic')
			command.add('-Djdk.http.auth.proxying.disabledSchemes=Digest, bAsIc')
		if (route == 'blocked')
			command.add('-Djdk.http.auth.tunneling.disabledSchemes=Basic')
		else if (store?.exists() && (mode.startsWith('modern-') || route in ['proxy', 'environment', 'redirect']))
			command.add('-Djdk.http.auth.tunneling.disabledSchemes=')
		command.addAll(['-cp', classpath, ProxyProbe.name, port.toString(), url, mode])
		def builder = new ProcessBuilder(command).inheritIO()
		if (route in ['environment', 'concurrent', 'excluded']) {
			def env = builder.environment()
			if (route == 'excluded')
				env.put('no_proxy', 'localhost,127.0.0.1')
			else
				env.remove('no_proxy')
			env.put(new URI(url).scheme + '_proxy', "http://${user}:proxy-pass@127.0.0.1:${port}".toString())
		}
		builder.start()
	}
}
