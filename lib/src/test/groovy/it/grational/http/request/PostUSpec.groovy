package it.grational.http.request

import spock.lang.*
import it.grational.http.header.Authorization
import it.grational.specification.MockServer
import it.grational.url.StructuredURL
import static java.nio.charset.StandardCharsets.*

// wiremock imports
import static com.github.tomakehurst.wiremock.client.WireMock.*
import com.github.tomakehurst.wiremock.client.BasicCredentials

class PostUSpec extends Specification {

	@Shared MockServer ms

	def setupSpec() {
		ms = new MockServer(port: 2020)
		ms.start()
		Integer.metaClass.getSeconds { delegate * 1000 }

  	ms.stubFor (
			post(urlPathEqualTo(ms.path))
			.willReturn (
				okJson(ms.ok.body)
			)
		)
	}

	def cleanupSpec() {
		ms.stop()
	}

	def "Should simply hit the target endpoint with a POST request without a payload"() {
		when:
			def response = new Post(url: ms.url).connect()
		then:
			ms.verify (
				1,
				postRequestedFor (
					urlPathEqualTo(ms.path)
				)
			)
		and:
			response.code() == ms.ok.code
			response.text() == ms.ok.body
	}
	
	def "Should hit the target endpoint #url using the POST method with the body #body"() {
		given:
			String inputBody = '{"id":1,"add":1.0}'
		and:
			String user = 'user'
			String pass = 'pass'
			Authorization authHeader = new Authorization (
				username: user,
				password: pass
			)
			String contentTypeHeader = 'application/json'
			String acceptHeader = 'application/json'

		when:
			def response = new Post (
				url: ms.url,
				body: inputBody,
				headers: [
					(authHeader.name()): authHeader.value(),
					'Content-Type': contentTypeHeader,
					Accept: acceptHeader
				]
			).connect()

		then:
			ms.verify (
				1,
				postRequestedFor (
					urlPathEqualTo(ms.path)
				)
				.withBasicAuth (
					new BasicCredentials (
						user,
						pass
					)
				)
				.withHeader (
					'Content-Type',
					containing(contentTypeHeader)
				)
				.withHeader (
					"Accept",
					equalTo(acceptHeader)
				)
				.withRequestBody (
					equalToJson(inputBody)
				)
			)
		and:
			response.code() == ms.ok.code
			response.text() == ms.ok.body
	}

	def "Should hit the target endpoint using an authenticated POST request with a body"() {
		given:
			String authPath = '/another/authenticated/path'
			String inputBody = '{"id":1,"add":1.0}'
		and:
			String user = 'user'
			String pass = 'pass'
			String contentTypeHeader = 'application/json'
			String acceptHeader = 'application/json'
		and:
  		ms.stubFor (
				post(urlPathEqualTo(authPath))
				.willReturn (
					okJson(ms.ok.body)
				)
			)


		when:
			def response = new Post (
				url: new StructuredURL (
					protocol: ms.protocol,
					username: user,
					password: pass,
					authority: ms.authority,
					path: authPath
				).toURL(),
				body: inputBody,
				headers: [
					'Content-Type': contentTypeHeader,
					Accept: acceptHeader
				]
			).connect()

		then:
			ms.verify (
				1,
				postRequestedFor (
					urlPathEqualTo(authPath)
				)
				.withBasicAuth (
					new BasicCredentials (
						user,
						pass
					)
				)
				.withHeader (
					'Content-Type',
					containing(contentTypeHeader)
				)
				.withHeader (
					"Accept",
					equalTo(acceptHeader)
				)
				.withRequestBody (
					equalToJson(inputBody)
				)
			)
		and:
			response.code() == ms.ok.code
			response.text() == ms.ok.body
	}

	def "Should be capable of interrupting a connection when it is slower then the read timeout"() {
		given:
			String delayedPath = '/more/delayed/path'
			URL delayedUrl = "${ms.origin}${delayedPath}".toURL()
			String inputBody = '{"id":1,"add":1.0}'
		and:
			Integer lessTime = 2.seconds
			Integer moreTime = 5.seconds
		and:
  		ms.stubFor (
				post(urlPathEqualTo(delayedPath))
				.willReturn (
					okJson(ms.ok.body)
					.withFixedDelay(moreTime)
				)
			)

		when:
			def response = new Post (
				url: delayedUrl,
				body: inputBody,
				readTimeout: lessTime
			).connect()

		then:
			ms.verify (
				1,
				postRequestedFor (
					urlPathEqualTo(delayedPath)
				)
			)
		and:
			def exception = thrown(SocketTimeoutException)
			exception.message == 'Read timed out'
	}

	def "Should obtain the desired response when the read timeout is greater than the response delay of the connection"() {
		given:
			String delayedPath = '/less/delayed/path'
			URL delayedUrl = "${ms.origin}${delayedPath}".toURL()
			String inputBody = '{"id":1,"add":1.0}'
		and:
			Integer lessTime = 2.seconds
			Integer moreTime = 5.seconds
		and:
  		ms.stubFor (
				post(urlPathEqualTo(delayedPath))
				.willReturn (
					okJson(ms.ok.body)
					.withFixedDelay(lessTime)
				)
			)

		when:
			def response = new Post (
				url: delayedUrl,
				body: inputBody,
				readTimeout: moreTime
			).connect()

		then:
			ms.verify (
				1,
				postRequestedFor (
					urlPathEqualTo(delayedPath)
				)
			)
		and:
			def exception = noExceptionThrown()
		and:
			response.code() == ms.ok.code
			response.text() == ms.ok.body
	}

	def "Should send a binary body as it is with the Content-Type given"() {
		given:
			String binaryPath = '/binary/path'
			// every byte value: 0x80-0xFF alone are not valid UTF-8, a text round trip would alter them
			byte[] photo = (0..255).collect { it as byte } as byte[]
			String contentType = 'image/jpeg'
		and:
			ms.stubFor (
				post(urlPathEqualTo(binaryPath))
				.willReturn (
					okJson(ms.ok.body)
				)
			)

		when:
			def response = new Post (
				url: "${ms.origin}${binaryPath}".toURL(),
				bytes: photo,
				headers: [
					'Content-Type': contentType
				]
			).connect()

		then:
			ms.verify (
				1,
				postRequestedFor (
					urlPathEqualTo(binaryPath)
				)
				.withHeader (
					'Content-Type',
					equalTo(contentType)
				)
				.withRequestBody (
					binaryEqualTo(photo)
				)
			)
		and:
			response.code() == ms.ok.code
			response.text() == ms.ok.body
	}

	def "Should send a binary body given to the positional constructor as it is"() {
		given:
			String binaryPath = '/positional/binary/path'
			byte[] photo = (0..255).collect { it as byte } as byte[]
			String contentType = 'image/png'
		and:
			ms.stubFor (
				post(urlPathEqualTo(binaryPath))
				.willReturn (
					okJson(ms.ok.body)
				)
			)

		when:
			def response = new Post (
				"${ms.origin}${binaryPath}".toURL(),
				photo,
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
				postRequestedFor (
					urlPathEqualTo(binaryPath)
				)
				.withHeader (
					'Content-Type',
					equalTo(contentType)
				)
				.withRequestBody (
					binaryEqualTo(photo)
				)
			)
		and:
			response.code() == ms.ok.code
	}

	def "Should hit the target endpoint with a POST request without a payload built by the #constructor constructor"() {
		given:
			String emptyPath = "/empty/${constructor.replace(' ', '-')}"
			URL emptyUrl = "${ms.origin}${emptyPath}".toURL()
		and:
			ms.stubFor (
				post(urlPathEqualTo(emptyPath))
				.willReturn (
					okJson(ms.ok.body)
				)
			)

		when:
			def response = request(emptyUrl).connect()

		then:
			ms.verify (
				1,
				postRequestedFor (
					urlPathEqualTo(emptyPath)
				)
			)
		and:
			response.code() == ms.ok.code

		where:
			constructor          | request
			'url'                | { URL u -> new Post(u) }
			'map'                | { URL u -> new Post(url: u) }
			'string typed null'  | { URL u -> new Post(u, (String) null, [:], null) }
			'bytes typed null'   | { URL u -> new Post(u, (byte[]) null, [:], null) }
	}

	def "Should still encode a string body with the #charset charset named in its Content-Type"() {
		given:
			String textPath = "/text/${charset.name()}"
			String text = 'caffè, perché'
		and:
			ms.stubFor (
				post(urlPathEqualTo(textPath))
				.willReturn (
					okJson(ms.ok.body)
				)
			)

		when:
			new Post (
				url: "${ms.origin}${textPath}".toURL(),
				body: text,
				headers: [
					'Content-Type': 'text/plain'
				],
				parameters: [
					charset: charset
				]
			).connect()

		then:
			ms.verify (
				1,
				postRequestedFor (
					urlPathEqualTo(textPath)
				)
				.withHeader (
					'Content-Type',
					equalToIgnoreCase("text/plain; charset=${charset.name()}")
				)
				.withRequestBody (
					binaryEqualTo(text.getBytes(charset))
				)
			)

		where:
			charset << [UTF_8, ISO_8859_1]
	}

	def "Should refuse a POST request with both a string body and a binary one"() {
		when:
			new Post (
				url: ms.url,
				body: 'text',
				bytes: [1, 2, 3] as byte[]
			)

		then:
			def exception = thrown(IllegalArgumentException)
			exception.message == '[Post] body and bytes cannot be combined'
	}

}
