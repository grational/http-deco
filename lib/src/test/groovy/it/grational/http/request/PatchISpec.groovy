package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import spock.lang.Specification
import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options

class PatchISpec extends Specification {
	private static final boolean JAVA_8 = System.getProperty('java.specification.version') == '1.8'
	private final WireMockServer server = new WireMockServer(options().bindAddress('127.0.0.1').dynamicPort())
	private URL target
	private final byte[] data = [0, -1, 42, 13, 10]

	def setup() {
		server.start()
		target = new URI(server.baseUrl() + '/order').toURL()
	}

	def cleanup() {
		server.stop()
	}

	def 'PATCH uses the real method or reports the minimum Java version before sending'() {
		given:
			server.stubFor(patch(urlEqualTo('/order')).willReturn(ok().withBody(data).withHeader('Set-Cookie', 'id=42')))
			def operation = new Patch(url: target, body: data, proxy: Proxy.NO_PROXY)
		expect:
			!operation.idempotent()
			if (JAVA_8) {
				try {
					operation.connect()
					assert false
				} catch (UnsupportedOperationException ex) {
					assert ex.message.contains('Java 11')
				}
				assert server.allServeEvents.empty
			} else {
				def reply = operation.connect()
				assert reply.bytes() == data
				assert reply.cookie('id').value == '42'
				server.verify(1, patchRequestedFor(urlEqualTo('/order')).withRequestBody(binaryEqualTo(data)))
			}
	}

}
