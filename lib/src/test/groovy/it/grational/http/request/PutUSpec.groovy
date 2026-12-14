package it.grational.http.request

import spock.lang.*
import it.grational.specification.MockServer

import static com.github.tomakehurst.wiremock.client.WireMock.*

class PutUSpec extends Specification {

	@Shared MockServer ms

	@Shared String contentTypeHeader = 'application/json; utf-8'
	@Shared String acceptHeader = 'application/json'

	def setupSpec() {
		ms = new MockServer(port: 3000)
		ms.start()

  	ms.stubFor (
			put(urlPathEqualTo(ms.path))
			.willReturn (
				okJson(ms.ok.body)
			)
		)
	}

	def cleanupSpec() {
		ms.stop()
	}

	def "Should simply hit the target endpoint with a PUT request without a payload"() {
		when:
			def response = new Put(url: ms.url).connect()

		then:
			ms.verify (
				1,
				putRequestedFor (
					urlPathEqualTo(ms.path)
				)
			)
		and:
			response.text() == ms.ok.body
	}

	def "Should hit the target endpoint with a PUT request with a certain string payload"() {
		given:
			String stringInput = '{"id":1,"add":1.0}'
		when:
			def result = new Put (
				url: ms.url,
				headers: [
					'Content-Type': 'application/json; utf-8'
				],
				body: stringInput
			).connect()

		then:
			ms.verify (
				1,
				putRequestedFor (
					urlPathEqualTo(ms.path)
				)
				.withHeader (
					'Content-Type',
					containing(contentTypeHeader)
				)
				.withRequestBody (
					equalToJson(stringInput)
				)
			)

		and:
			result.text() == ms.ok.body
	}

	def "Should hit the target endpoint with a PUT request with a binary payload sent as it is"() {
		given:
			String binaryPath = '/binary/path'
			// every byte value: 0x80-0xFF alone are not valid UTF-8, a text round trip would alter them
			byte[] document = (0..255).collect { it as byte } as byte[]
			String contentType = 'application/pdf'
		and:
			ms.stubFor (
				put(urlPathEqualTo(binaryPath))
				.willReturn (
					okJson(ms.ok.body)
				)
			)

		when:
			def result = new Put (
				url: "${ms.origin}${binaryPath}".toURL(),
				headers: [
					'Content-Type': contentType
				],
				bytes: document
			).connect()

		then:
			ms.verify (
				1,
				putRequestedFor (
					urlPathEqualTo(binaryPath)
				)
				.withHeader (
					'Content-Type',
					equalTo(contentType)
				)
				.withRequestBody (
					binaryEqualTo(document)
				)
			)

		and:
			result.text() == ms.ok.body
	}

	def "Should send a binary body given to the positional constructor as it is"() {
		given:
			String binaryPath = '/positional/binary/path'
			byte[] document = (0..255).collect { it as byte } as byte[]
			String contentType = 'application/octet-stream'
		and:
			ms.stubFor (
				put(urlPathEqualTo(binaryPath))
				.willReturn (
					okJson(ms.ok.body)
				)
			)

		when:
			def result = new Put (
				"${ms.origin}${binaryPath}".toURL(),
				document,
				[
					headers: [
						'Content-Type': contentType
					]
				],
				null
			).connect()

		then:
			ms.verify (
				1,
				putRequestedFor (
					urlPathEqualTo(binaryPath)
				)
				.withHeader (
					'Content-Type',
					equalTo(contentType)
				)
				.withRequestBody (
					binaryEqualTo(document)
				)
			)

		and:
			result.text() == ms.ok.body
	}

	def "Should hit the target endpoint with a PUT request without a payload built by the #constructor constructor"() {
		given:
			String emptyPath = "/empty/${constructor.replace(' ', '-')}"
			URL emptyUrl = "${ms.origin}${emptyPath}".toURL()
		and:
			ms.stubFor (
				put(urlPathEqualTo(emptyPath))
				.willReturn (
					okJson(ms.ok.body)
				)
			)

		when:
			def result = request(emptyUrl).connect()

		then:
			ms.verify (
				1,
				putRequestedFor (
					urlPathEqualTo(emptyPath)
				)
			)

		and:
			result.text() == ms.ok.body

		where:
			constructor          | request
			'url'                | { URL u -> new Put(u) }
			'map'                | { URL u -> new Put(url: u) }
			'string typed null'  | { URL u -> new Put(u, (String) null, [:], null) }
			'bytes typed null'   | { URL u -> new Put(u, (byte[]) null, [:], null) }
	}

	def "Should refuse a PUT request with both a string body and a binary one"() {
		when:
			new Put (
				url: ms.url,
				body: 'text',
				bytes: [1, 2, 3] as byte[]
			)

		then:
			def exception = thrown(IllegalArgumentException)
			exception.message == '[Put] body and bytes cannot be combined'
	}

}
