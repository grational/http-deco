package it.grational.http.request

import it.grational.http.response.StoredResponse
import spock.lang.Specification

class TransportUSpec extends Specification {
	private static final URL TARGET = new URL('http://example.invalid/path')

	def 'the transport sees the final signed bytes on both sides of a redirect'() {
		given:
			def sent = []
			def transport = { PreparedRequest request ->
				sent << request
				return sent.size() == 1 ?
					new StoredResponse(TARGET, 303, [Location: ['/result?q=one+two']], new byte[0]) :
					new StoredResponse(request.url(), 200, [:], 'done'.bytes)
			} as Transport
			byte[] data = [1, 0, -1]
			def upload = new Post(url: TARGET, body: data, transport: transport)
			def operation = new AwsSignV4(new Redirections(upload), 's3', 'eu-west-1', 'key', 'secret')
		expect:
			operation.connect().text() == 'done'
			sent*.method() == ['POST', 'GET']
			sent*.url()*.file == ['/path', '/result?q=one+two']
			sent[0].body() == data
			sent[1].body() == null
			sent[0].headers()['X-Amz-Content-Sha256'] == data.digest('SHA-256')
			sent[1].headers()['X-Amz-Content-Sha256'] == new byte[0].digest('SHA-256')
			sent[0].headers().Authorization != sent[1].headers().Authorization
	}

	def 'transport failures of uncertain timing cannot replay a POST'() {
		given:
			def sent = 0
			def transport = { sent++; throw new ConnectException('uncertain') } as Transport
		when:
			new Retry(new Post(TARGET).withParameter('transport', transport)).connect()
		then:
			thrown(ConnectException)
			sent == 1
	}

	def 'reject invalid transport at construction'() {
		when:
			new Get(url: TARGET, transport: 'invalid')
		then:
			thrown(IllegalArgumentException)
	}
}
