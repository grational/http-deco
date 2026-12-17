package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import it.grational.test.LocalCertificates
import spock.lang.Isolated
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir

import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLHandshakeException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateRevokedException

import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options

@Isolated
class GetISpec extends Specification {
	@TempDir @Shared File directory
	@Shared LocalCertificates certificates

	def setupSpec() {
		certificates = new LocalCertificates(directory)
	}

	def 'local certificate validation for #scenario with and without insecure mode'() {
		given:
			def previous = HttpsURLConnection.defaultSSLSocketFactory
			def server = new WireMockServer(options().bindAddress('127.0.0.1').httpDisabled(true)
				.dynamicHttpsPort().keystorePath(certificates.serverStore(scenario)).keystoreType('JKS')
				.keystorePassword('test-only').keyManagerPassword('test-only'))
			server.start()
			server.stubFor(get(urlEqualTo('/test')).willReturn(ok(scenario)))
			def target = new URL("https://127.0.0.1:${server.httpsPort()}/test")
			def factory = certificates.clientFactory(scenario)
			HttpsURLConnection.defaultSSLSocketFactory = factory
			def request = new Get(url: target, proxy: Proxy.NO_PROXY, connectTimeout: 3000, readTimeout: 3000)

		when:
			def response = request.withParameter('insecure', true).connect()

		then:
			response.code() == 200
			response.text() == scenario
			HttpsURLConnection.defaultSSLSocketFactory.is(factory)

		when:
			def failure
			try {
				response = request.withParameter('insecure', false).connect()
			} catch (BeforeSendException ex) {
				failure = ex.cause
			}

		then:
			if (scenario == 'trusted') {
				assert failure == null
				assert response.text() == scenario
			} else {
				assert failure instanceof SSLHandshakeException
				def chain = []
				while (failure) {
					chain << failure
					failure = failure.cause
				}
				if (scenario == 'revoked')
					assert chain.any { it instanceof CertificateRevokedException }
				if (scenario == 'expired')
					assert chain.any { it instanceof CertificateExpiredException }
				if (scenario == 'pinning-test')
					assert chain.any { it.message == 'Server key mismatch' }
			}
			server.verify(scenario == 'trusted' ? 2 : 1, getRequestedFor(urlEqualTo('/test')))

		cleanup:
			HttpsURLConnection.defaultSSLSocketFactory = previous
			server?.stop()

		where:
			scenario << ['trusted', 'expired', 'wrong.host', 'self-signed', 'untrusted-root', 'revoked', 'pinning-test']
	}
}
