package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import it.grational.test.LocalCertificates
import spock.lang.Shared
import spock.lang.Isolated
import javax.net.ssl.SSLContext
import spock.lang.Specification
import spock.lang.TempDir
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.Duration
import java.time.Instant
import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options

@Isolated
class CertificateTrustISpec extends Specification {
	@TempDir @Shared File directory
	@Shared LocalCertificates certificates
	@Shared Map stores = [:]

	def setupSpec() {
		certificates = new LocalCertificates(directory)
		['trusted', 'expired', 'future', 'wrong.host', 'expired-wrong', 'self-signed', 'untrusted-root', 'revoked', 'pinning-test'].each { name ->
			stores[name] = certificates.serverStore(name)
		}
	}

	private X509Certificate leaf(String name) {
		def store = KeyStore.getInstance('JKS')
		new File(stores[name]).withInputStream { store.load(it, 'test-only'.toCharArray()) }
		return store.getCertificate('server') as X509Certificate
	}

	private WireMockServer local(String name) {
		def server = new WireMockServer(options().bindAddress('127.0.0.1').httpDisabled(true)
			.dynamicHttpsPort().keystorePath(stores[name]).keystoreType('JKS')
			.keystorePassword('test-only').keyManagerPassword('test-only'))
		server.start()
		server.stubFor(any(anyUrl()).willReturn(ok('done')))
		return server
	}

	private static HttpRequest operationFor(WireMockServer server, boolean modern) {
		Map input = [url: "https://127.0.0.1:${server.httpsPort()}/test",
			proxy: Proxy.NO_PROXY, connectTimeout: 5000, readTimeout: 5000]
		return modern ? new Patch(input) : new Get(input)
	}

	private static boolean rejected(HttpRequest request) {
		try {
			request.connect()
			return false
		} catch (IOException failure) {
			Throwable cause = failure
			while (cause != null) {
				if (cause instanceof SSLException) return true
				cause = cause.cause
			}
			throw failure
		}
	}

	def 'exact certificate trust for #scenario stays local, modern client = #modern'() {
		given:
			def server = local(scenario)
			def factory = HttpsURLConnection.defaultSSLSocketFactory
			def verifier = HttpsURLConnection.defaultHostnameVerifier
			def trust = new TrustedCertificate(leaf(scenario))
			def accepted = !scenario.contains('wrong')
		expect:
			rejected(operationFor(server, modern))
			if (accepted)
				assert operationFor(server, modern).withParameter('trust', trust).connect().text() == 'done'
			else
				assert rejected(operationFor(server, modern).withParameter('trust', trust))
			// Different DER encoding, even for the same issuer, subject and public key.
			rejected(operationFor(server, modern).withParameter('trust', new TrustedCertificate(leaf('trusted'))))
			rejected(operationFor(server, modern))
			server.allServeEvents.size() == (accepted ? 1 : 0)
			HttpsURLConnection.defaultSSLSocketFactory.is(factory)
			HttpsURLConnection.defaultHostnameVerifier.is(verifier)
		cleanup:
			server?.stop()
		where:
			[scenario, modern] << [['expired', 'future', 'wrong.host', 'expired-wrong'], transports()].combinations()
	}

	def 'temporary trust expires on the same request at the original deadline, modern client = #modern'() {
		given:
			def server = local('expired')
			def clock = new TestClock()
			def trust = new TemporaryTrust(leaf('expired'), Duration.ofHours(1), clock)
			def operation = operationFor(server, modern).withParameter('trust', trust)
		expect:
			operation.connect().text() == 'done'
		when:
			clock.now = clock.now.plusSeconds(3600)
			operation.connect()
		then:
			thrown(SSLException)
			server.allServeEvents.size() == 1
			operation.withParameter('insecure', true).connect().text() == 'done'
		when:
			operation.withParameter('insecure', false).connect()
		then:
			thrown(SSLException)
			server.allServeEvents.size() == 2
		cleanup:
			server?.stop()
		where:
			modern << transports()
	}

	def 'trusted redirects never transfer the exception across ports, modern client = #modern'() {
		given:
			def server = local('expired')
			def other = local('expired')
			server.stubFor(any(anyUrl()).atPriority(1).willReturn(aResponse().withStatus(303)
				.withHeader('Location', "https://127.0.0.1:${other.httpsPort()}/elsewhere")))
			def operation = operationFor(server, modern).withParameter('trust', new TrustedCertificate(leaf('expired')))
		expect:
			operation.connect().code() == 303
			new Redirections(operation).connect().code() == 303
			other.allServeEvents.empty
		cleanup:
			other?.stop()
			server?.stop()
		where:
			modern << transports()
	}

	def 'insecure bypasses certificate and hostname checks for #scenario on this request only, modern = #modern'() {
		given:
			def server = local(scenario)
			def operation = operationFor(server, modern)
			def previous = SSLContext.getDefault()
			def previousFactory = HttpsURLConnection.defaultSSLSocketFactory
			def context = certificates.clientContext(scenario)
			def factory = context.socketFactory
			SSLContext.setDefault(context)
			HttpsURLConnection.defaultSSLSocketFactory = factory
			def verifier = HttpsURLConnection.defaultHostnameVerifier
			def property = 'jdk.internal.httpclient.disableHostnameVerification'
			def initial = System.getProperty(property)
		expect:
			operation.withParameter('insecure', true).connect().text() == 'done'
			rejected(operationFor(server, modern))
			rejected(operation.withParameter('insecure', false))
			server.allServeEvents.size() == 1
			SSLContext.getDefault().is(context)
			HttpsURLConnection.defaultSSLSocketFactory.is(factory)
			HttpsURLConnection.defaultHostnameVerifier.is(verifier)
			System.getProperty(property) == initial
		cleanup:
			SSLContext.setDefault(previous)
			HttpsURLConnection.defaultSSLSocketFactory = previousFactory
			server?.stop()
		where:
			[scenario, modern] << [['expired', 'future', 'wrong.host', 'expired-wrong', 'self-signed', 'untrusted-root', 'revoked', 'pinning-test'],
				transports()].combinations()
	}

	def 'explicit insecure overrides a different certificate until switched off, modern = #modern'() {
		given:
			def server = local('expired')
			def params = [url: "https://127.0.0.1:${server.httpsPort()}/test", proxy: Proxy.NO_PROXY,
				insecure: true, trust: new TrustedCertificate(leaf('trusted'))]
			def operation = modern ? new Patch(params) : new Get(params)
		expect:
			operation.connect().text() == 'done'
			rejected(operation.withParameter('insecure', false))
			operation.withParameter('insecure', true).withParameter('trust', params.trust).connect().text() == 'done'
			server.allServeEvents.size() == 2
		cleanup:
			server?.stop()
		where:
			modern << transports()
	}

	def 'trust rejects plain addresses and invalid deadlines'() {
		given:
			def cert = leaf('expired')
			def trust = new TrustedCertificate(cert)
		when:
			new Post(url: 'http://localhost', trust: trust)
		then:
			thrown(IllegalArgumentException)
		when:
			new TemporaryTrust(cert, Duration.ZERO)
		then:
			thrown(IllegalArgumentException)
	}

	private static class TestClock extends Clock {
		Instant now = Instant.parse('2026-01-01T00:00:00Z')
		Instant instant() { now }
		ZoneId getZone() { ZoneOffset.UTC }
		Clock withZone(ZoneId zone) { Clock.fixed(now, zone) }
	}

	private static List transports() {
		System.getProperty('java.specification.version') == '1.8' ? [false] : [false, true]
	}
}
