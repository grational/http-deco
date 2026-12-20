package it.grational.http.request

import spock.lang.Specification
import static java.nio.charset.StandardCharsets.ISO_8859_1

class ParametersUSpec extends Specification {
	private static final URL TARGET = new URL('https://example.invalid/')

	def 'a malformed request fails at construction for #key'() {
		when:
			create()

		then:
			def failure = thrown(IllegalArgumentException)
			failure.message.contains(key)
			!failure.message.contains('sensitive')

		where:
			key              | create
			'url'            | { new Get([:]) }
			'readTimeout'    | { new Post(url: TARGET, readTimout: 'sensitive') }
			'readTimeout'    | { new Get(TARGET, [readTimout: 50], null) }
			'readTimeout'    | { new Head(TARGET).withParameter('readTimout', 2000) }
			'connectTimeout' | { new Delete(url: TARGET, parameters: [connectTimeout: -1]) }
			'readTimeout'    | { new Get(url: TARGET, readTimeout: 1.5) }
			'insecure'       | { new Get(TARGET).withParameter('insecure', 'false') }
			'body'           | { new Get(url: TARGET, body: 'sensitive') }
			'body'           | { new JsonPost(url: TARGET, body: [id: 42]) }
			'map'            | { new JsonPut(url: TARGET, map: [:], json: '{}') }
			'json'           | { new JsonPost(url: TARGET) }
			'form'           | { new FormUrlencodedPost(url: TARGET, form: 'sensitive') }
			'body'           | { new Post(url: TARGET, body: [id: 42]) }
			'headers'        | { new Put(url: TARGET, headers: 'sensitive') }
			'cookies'        | { new Post(url: TARGET, cookies: []) }
			'proxy'          | { new Post(url: TARGET, proxy: 'sensitive') }
	}

	def 'nested options are preserved and caller maps are not modified'() {
		given:
			def headers = ['x-test': 'one']
			def options = [headers: headers, charset: ISO_8859_1, readTimeout: 500]
			def input = [url: TARGET, parameters: options, map: [id: 42]]

		when:
			def request = new JsonPost(input).withHeader('another', 'two')

		then:
			options == [headers: ['x-test': 'one'], charset: ISO_8859_1, readTimeout: 500]
			request.parameters.headers['x-test'] == 'one'
			request.parameters.readTimeout == 500
			request.charset == ISO_8859_1
			new String(request.bodyBytes(), ISO_8859_1) == '{"id":42}'
	}

	def 'a fluent proxy override selects the route'() {
		expect:
			new Get(TARGET).withParameter('proxy', Proxy.NO_PROXY).proxy == Proxy.NO_PROXY
	}

	def 'empty object or array are real JSON payloads'() {
		expect:
			new String(new JsonPut(url: TARGET, map: [:]).bodyBytes(), 'UTF-8') == '{}'
			new String(new JsonPost(url: TARGET, map: []).bodyBytes(), 'UTF-8') == '[]'
	}
}
