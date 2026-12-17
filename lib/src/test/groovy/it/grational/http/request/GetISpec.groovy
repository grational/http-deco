package it.grational.http.request

import spock.lang.*
import it.grational.http.response.HttpResponse
import static java.net.HttpURLConnection.*

class GetISpec extends Specification {

	// The external host can time out. Never retry a failed certificate assertion.
	@spock.lang.Retry(count = 2, condition = {
		failure instanceof SocketTimeoutException || failure.cause instanceof SocketTimeoutException
	})
	@Unroll
	def "Should allow #check certificates in insecure test mode"() {
		when:
			HttpResponse response = new Get (
				url: "https://${check}.badssl.com".toURL(),
				connectTimeout: 10000,
				readTimeout: 10000
			)
			.withParameter('insecure', true)
			.connect()

		then:
			response.code() == HTTP_OK
			response.text() =~ /${check}.*badssl\.com/

		where:
			check << [
				'expired',
				'wrong.host',
				'self-signed',
				'untrusted-root',
				'revoked',
				'pinning-test'
			]
	}

}
