package it.grational.http.request

import spock.lang.Specification
import it.grational.test.RequestExtension
import static java.nio.charset.StandardCharsets.ISO_8859_1

class PreparedRequestUSpec extends Specification {
	private static final URL TARGET = new URL('http://example.invalid/path')

	def 'the prepared message owns its body, headers and options'() {
		given:
			byte[] data = [1, 0, -1]
			def upload = new Post(url: TARGET, body: data, headers: ['Content-Type': 'image/png'],
				cookies: [id: 42], readTimeout: 250, proxy: Proxy.NO_PROXY)
		when:
			def prepared = upload.prepare()
			data[0] = 4
			prepared.body()[1] = 6
			upload.withHeader('secret', 'later').withCookie('name', 'late').withParameter('readTimeout', 100)
		then:
			prepared.method() == 'POST'
			prepared.url().toExternalForm() == TARGET.toExternalForm()
			prepared.headers()['content-type'] == 'image/png'
			prepared.headers()['Cookie'] == 'id=42;'
			!prepared.headers().containsKey('secret')
			prepared.body() == ([1, 0, -1] as byte[])
			prepared.options().readTimeout == 250
			prepared.proxy() == Proxy.NO_PROXY
		when:
			prepared.headers()['x'] = 'y'
		then:
			thrown(UnsupportedOperationException)
		when:
			prepared.options().readTimeout = 2
		then:
			thrown(UnsupportedOperationException)
	}

	def 'preparation uses the final charset and moves credentials out of the address'() {
		given:
			def request = new Put(url: TARGET, body: 'è', headers: ['Content-Type': 'text/plain'])
				.withParameter('charset', ISO_8859_1).withBasicAuth('foo','bar')
		when:
			def prepared = request.prepare()
		then:
			prepared.body() == 'è'.getBytes(ISO_8859_1)
			prepared.headers()['Content-Type'] == 'text/plain; charset=iso-8859-1'
			prepared.headers().authorization == 'Basic Zm9vOmJhcg=='
			prepared.url().userInfo == null
			new Post(TARGET).prepare().body().length == 0
			new Get(TARGET).prepare().body() == null
	}

	def 'Java subclasses retain the 6.0.0 extension points and isolated redirect copies'() {
		given:
			def upload = new RequestExtension(TARGET)
			def wrapper = new RequestExtension.Decorator(upload)
		when:
			def redirected = upload.asGet().prepare()
		then:
			!wrapper.copy().is(wrapper)
			wrapper.copy().prepare().method() == 'POST'
			upload.prepare().headers()['Content-Type'] == 'application/octet-stream'
			upload.prepare().body() == ([1, 2, 3] as byte[])
			redirected.method() == 'GET'
			redirected.body() == null
			!redirected.headers().containsKey('Content-Type')
			redirected.options().followRedirects == false
			StandardRequest.getConstructor() != null
	}

	def 'proxy credentials never become origin headers, even with mixed casing or a direct route'() {
		given:
			def supplied = ['Proxy-Authorization': 'stale', Authorization: 'Bearer service']
			def request = new Get(url: TARGET, headers: supplied, proxy: Proxy.NO_PROXY)
				.withHeader('pRoXy-aUtHoRiZaTiOn', 'manual')
		expect:
			request.prepare().headers() == [Authorization: 'Bearer service']
			supplied['Proxy-Authorization'] == 'stale'
	}
}
