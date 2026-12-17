package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import spock.lang.Specification

import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED
import static java.nio.charset.StandardCharsets.*

class BinaryRequestUSpec extends Specification {

	private final WireMockServer server = new WireMockServer(options().dynamicPort())
	private final byte[] photo = [0xff, 0xd8, 0, 0x80, 0xff, 0xd9] as byte[]
	private URL target

	def setup() {
		server.start()
		target = new URI(server.baseUrl() + '/upload').toURL()
		server.stubFor(any(urlEqualTo('/upload')).willReturn(ok()))
	}

	def cleanup() {
		server.stop()
	}

	def '#method sends all 256 byte values unchanged with the exact media type'() {
		given:
			byte[] content = (0..255).collect { it as byte } as byte[]
			def request = type.newInstance(
				url: target,
				body: content,
				headers: ['Content-Type': mediaType],
				proxy: Proxy.NO_PROXY
			)

		when:
			def response = request.connect()

		then:
			response.code() == 200
			server.allServeEvents.size() == 1
			def received = server.allServeEvents.first().request
			received.method.toString() == method
			received.getHeader('Content-Type') == mediaType
			received.body == content

		where:
			type | method | mediaType
			Post | 'POST' | 'image/jpeg'
			Put  | 'PUT'  | 'application/pdf'
	}

	def '#type.simpleName encodes text with #charset and declares the same charset'() {
		given:
			String text = 'caffè, perché'
			def request = type.newInstance(
				url: target,
				body: text,
				headers: ['Content-Type': 'text/plain'],
				parameters: [charset: charset],
				proxy: Proxy.NO_PROXY
			)

		when:
			request.connect()

		then:
			server.allServeEvents.size() == 1
			def received = server.allServeEvents.first().request
			received.getHeader('Content-Type').equalsIgnoreCase("text/plain; charset=${charset.name()}")
			received.body == text.getBytes(charset)

		where:
			type | charset
			Post | UTF_8
			Post | ISO_8859_1
			Put  | UTF_8
			Put  | ISO_8859_1
	}

	def '#type.simpleName writes an explicitly empty array as a zero-length body'() {
		when:
			type.newInstance(url: target, body: new byte[0], proxy: Proxy.NO_PROXY, headers: ['Content-Type': 'image/png']).connect()

		then:
			server.allServeEvents.size() == 1
			def received = server.allServeEvents.first().request
			received.getHeader('Content-Length') == '0'
			received.getHeader('Content-Type') == 'image/png'
			received.body.length == 0

		where:
			type << [Post, Put]
	}

	def 'a positional null keeps working for #constructor'() {
		when:
			def response = request(target).connect()

		then:
			response.code() == 200
			server.allServeEvents.first().request.body.length == 0

		where:
			constructor          | request
			'Post literal'       | { u -> new Post(u, null, [:], Proxy.NO_PROXY) }
			'Put literal'        | { u -> new Put(u, null, [:], Proxy.NO_PROXY) }
			'Post null variable' | { u -> String text = null; new Post(u, text, [:], Proxy.NO_PROXY) }
			'Put null variable'  | { u -> String text = null; new Put(u, text, [:], Proxy.NO_PROXY) }
	}

	def 'an unsupported bytes argument cannot silently lose the payload for #type.simpleName'() {
		when:
			type.newInstance(url: target, bytes: photo)

		then:
			def error = thrown(IllegalArgumentException)
			error.message.contains('body')

		where:
			type << [Post, Put]
	}

	def 'interpolated strings still use the text path and preserve an explicit charset'() {
		given:
			def value = 'caffè'
			def upload = new Post(
				url: target, body: "test ${value}", proxy: Proxy.NO_PROXY,
				headers: ['content-type': 'text/plain; Charset=UTF-8']
			)

		when:
			upload.connect()

		then:
			server.allServeEvents.size() == 1
			def received = server.allServeEvents.first().request
			upload.parameters.headers['content-type'] == 'text/plain; Charset=UTF-8'
			received.getHeader('Content-Type').equalsIgnoreCase('text/plain; Charset=UTF-8')
			received.body == 'test caffè'.getBytes(UTF_8)
	}

	def 'the request owns its bytes and only prints their length'() {
		given:
			byte[] input = Arrays.copyOf(photo, photo.length)
			def request = new Post(url: target, body: input, proxy: Proxy.NO_PROXY)

		when:
			Arrays.fill(input, (byte) 42)
			request.connect()

		then:
			request.toString().readLines().find { it.startsWith('body:') } == 'body: 6 bytes'
			!request.toString().contains(Arrays.toString(photo))
			server.allServeEvents.first().request.body == photo
	}

	def 'a 303 discards the body and #header on the following request'() {
		given:
			server.stubFor(post(urlEqualTo('/upload')).willReturn(
				aResponse().withStatus(303).withHeader('Location', '/result')
			))
			server.stubFor(get(urlEqualTo('/result')).willReturn(ok()))
			def upload = new Post(url: target, body: photo, headers: [(header): 'image/jpeg'], proxy: Proxy.NO_PROXY)

		when:
			def response = new Redirections(upload).connect()

		then:
			response.code() == 200
			server.verify(1, postRequestedFor(urlEqualTo('/upload')).withRequestBody(binaryEqualTo(photo)))
			server.verify(1, getRequestedFor(urlEqualTo('/result')).withHeader('Content-Type', absent()))
			server.findAll(getRequestedFor(urlEqualTo('/result'))).first().body.length == 0

		where:
			header << ['Content-Type', 'content-type']
	}

	def 'a #code redirect preserves the bytes and the media type'() {
		given:
			server.stubFor(post(urlEqualTo('/upload')).willReturn(
				aResponse().withStatus(code).withHeader('Location', '/destination')
			))
			server.stubFor(post(urlEqualTo('/destination')).willReturn(ok()))
			def upload = new Post(url: target, body: photo, headers: ['Content-Type': 'image/jpeg'], proxy: Proxy.NO_PROXY)

		when:
			def response = new Redirections(upload, new FullRetry()).connect()

		then:
			response.code() == 200
			server.verify(1, postRequestedFor(urlEqualTo('/destination'))
				.withHeader('Content-Type', equalTo('image/jpeg')).withRequestBody(binaryEqualTo(photo)))

		where:
			code << [307, 308]
	}

	def 'a 503 followed by a 200 sends the same bytes and media type twice'() {
		given:
			server.stubFor(post(urlEqualTo('/upload')).inScenario('retry')
				.whenScenarioStateIs(STARTED).willReturn(aResponse().withStatus(503)).willSetStateTo('ready'))
			server.stubFor(post(urlEqualTo('/upload')).inScenario('retry')
				.whenScenarioStateIs('ready').willReturn(ok().withBody(photo)))
			def upload = new Post(url: target, body: photo, headers: ['Content-Type': 'image/jpeg'], proxy: Proxy.NO_PROXY)

		when:
			def response = new Retry(upload, new FullRetry(), 2, { attempt, limit -> }).connect()

		then:
			response.bytes() == photo
			server.verify(2, postRequestedFor(urlEqualTo('/upload'))
				.withHeader('Content-Type', equalTo('image/jpeg')).withRequestBody(binaryEqualTo(photo)))
	}
}
