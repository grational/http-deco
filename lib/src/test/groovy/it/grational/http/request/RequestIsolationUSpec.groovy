package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import spock.lang.Specification

import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLHandshakeException

import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options

class RequestIsolationUSpec extends Specification {
	private final WireMockServer server = new WireMockServer(options().bindAddress('127.0.0.1')
		.dynamicPort().dynamicHttpsPort())

	def setup() {
		server.start()
		server.stubFor(get(urlEqualTo('/one')).willReturn(ok('one').withHeader('Set-Cookie', 'user=one; Path=/')))
		server.stubFor(get(urlEqualTo('/two')).willReturn(ok('two')))
	}

	def cleanup() {
		server.stop()
	}

	def 'diagnostics do not include credentials, cookies, headers, query strings or payloads'() {
		given:
			def url = new URL("http://127.0.0.1:${server.port()}/one?key=private-query")
			def request = new Post(url: url, proxy: Proxy.NO_PROXY, body: 'private-body',
				headers: ['Authorization': 'private-token', 'X-Api-Key': 'private-key'],
				cookies: [id: 'private-cookie']).withBasicAuth('user', 'private-password')
			def response = request.connect()

		expect:
			!request.toString().contains('private-')
			!response.toString().contains('private-')
	}

	def 'one insecure connection cannot disable verification on the next one'() {
		given:
			def factory = HttpsURLConnection.defaultSSLSocketFactory
			def verifier = HttpsURLConnection.defaultHostnameVerifier
			def extension = System.getProperty('jsse.enableSNIExtension')
			def target = new URL("https://127.0.0.1:${server.httpsPort()}/one")

		expect:
			new Get(url: target, proxy: Proxy.NO_PROXY).withParameter('insecure', true).connect().text() == 'one'
			HttpsURLConnection.defaultSSLSocketFactory.is(factory)
			HttpsURLConnection.defaultHostnameVerifier.is(verifier)
			System.getProperty('jsse.enableSNIExtension') == extension

		when:
			new Get(url: target, proxy: Proxy.NO_PROXY).connect()

		then:
			def failure = thrown(BeforeSendException)
			failure.cause instanceof SSLHandshakeException

		cleanup:
			HttpsURLConnection.defaultSSLSocketFactory = factory
			HttpsURLConnection.defaultHostnameVerifier = verifier
			if (extension == null)
				System.clearProperty('jsse.enableSNIExtension')
			else
				System.setProperty('jsse.enableSNIExtension', extension)
	}

	def 'cookies belong to their response even if the application has no cookie manager'() {
		given:
			def previous = CookieHandler.default
			CookieHandler.default = null

		when:
			def first = new Get(url: new URL("http://127.0.0.1:${server.port()}" + '/one'), proxy: Proxy.NO_PROXY).connect()
			def second = new Get(url: new URL("http://127.0.0.1:${server.port()}" + '/two'), proxy: Proxy.NO_PROXY).connect()

		then:
			first.cookie('user').value == 'one'
			second.cookie('user') == null
			server.verify(1, getRequestedFor(urlEqualTo('/two')).withHeader('Cookie', absent()))
			CookieHandler.default == null

		cleanup:
			CookieHandler.default = previous
	}

	def 'an application can opt into cookie sharing without changing what each response received'() {
		given:
			def previous = CookieHandler.default
			def manager = new CookieManager()
			CookieHandler.default = manager

		when:
			def first = new Get(url: new URL("http://127.0.0.1:${server.port()}" + '/one'), proxy: Proxy.NO_PROXY).connect()
			def second = new Get(url: new URL("http://127.0.0.1:${server.port()}" + '/two'), proxy: Proxy.NO_PROXY).connect()

		then:
			first.cookie('user').value == 'one'
			server.verify(1, getRequestedFor(urlEqualTo('/two')).withHeader('Cookie', containing('user=one')))
			second.cookie('user') == null
			CookieHandler.default.is(manager)

		cleanup:
			CookieHandler.default = previous
	}
}
