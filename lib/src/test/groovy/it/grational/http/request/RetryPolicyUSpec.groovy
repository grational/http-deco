package it.grational.http.request

import it.grational.http.response.HttpResponse
import spock.lang.Specification

import javax.net.ssl.SSLHandshakeException

class RetryPolicyUSpec extends Specification {
	private static final URL TARGET = new URL('http://example.test/')

	def 'the default policy inherits idempotence from the request through decorators'() {
		expect:
			request.idempotent() == replay
			new Redirections(new Retry(request)).idempotent() == replay
			new AutomaticRetry().retry(request, new SocketTimeoutException()) == replay

		where:
			request                             | replay
			new Get(TARGET)                     | true
			new Head(TARGET)                    | true
			new Put(TARGET)                     | true
			new Delete(TARGET)                  | true
			new Post(TARGET)                    | false
			new JsonPost(TARGET, [id: 42])      | false
			new FormUrlencodedPost(TARGET, [:]) | false
	}

	def 'unknown requests do not opt in to retries by accident'() {
		given:
			HttpRequest request = Mock()
			def error = new HttpResponse.CustomResponse(500, new ByteArrayInputStream(new byte[0]),
				true, new IOException('unavailable'))

		when:
			def result = new Retry(request, 3, { n, max -> assert false }).connect()

		then:
			1 * request.connect() >> error
			result.is(error)
			!new AutomaticRetry().retry(request, new ConnectException('phase unknown'))
	}

	def 'only a failure in connect is known to precede transmission (#phase)'() {
		given:
			def handler = new FailAt(phase)
			def request = new Post(url: new URL(null, 'http://example.test/', handler),
				body: 'change', proxy: Proxy.NO_PROXY)
			def waits = []

		when:
			new Retry(request, 2, { n, max -> waits << n }).connect()

		then:
			def failure = thrown(Exception)
			(phase == 'connect' ? failure.cause : failure) instanceof SocketTimeoutException
			handler.attempts == attempts
			waits == (attempts == 2 ? [1] : [])

		where:
			phase     | attempts
			'connect' | 2
			'output'  | 1
			'status'  | 1
	}

	def 'a real connection refusal can be retried before sending a POST'() {
		given:
			def listener = new ServerSocket(0, 1, InetAddress.getByName('127.0.0.1'))
			def url = new URL("http://127.0.0.1:${listener.localPort}/")
			listener.close()
			def waits = []

		when:
			new Retry(new Post(url: url, proxy: Proxy.NO_PROXY), 2, { n, max -> waits << [n, max] }).connect()

		then:
			def failure = thrown(RuntimeException)
			failure.cause instanceof ConnectException
			waits == [[1, 2]]
	}

	def 'only transient causes qualify as pre-send failures'() {
		expect:
			new AutomaticRetry().retry(new Post(TARGET), new BeforeSendException(cause)) == allowed
			new BeforeSendRetry().retry(new Get(TARGET), new BeforeSendException(cause)) == allowed

		where:
			cause                                  | allowed
			new ConnectException()                 | true
			new UnknownHostException()             | true
			new NoRouteToHostException()           | true
			new SocketTimeoutException()           | true
			new SSLHandshakeException('untrusted') | false
			new ProtocolException()                | false
			new IOException('407')                 | false
			new InterruptedIOException()           | false
	}

	def 'an explicit policy controls whether an incomplete body can trigger another call'() {
		given:
			def request = Mock(HttpRequest) { idempotent() >> idempotentMethod }
			def broken = new HttpResponse.CustomResponse(201, new InputStream() {
				@Override int read() { throw new SocketTimeoutException('partial reply') }
			})
			def ok = new HttpResponse.CustomResponse(200, new ByteArrayInputStream('done'.bytes))
			def waits = []
			attempts * request.connect() >>> [broken, ok]
			def response = new Retry(request, policy, 2, { n, max -> waits << n }).connect()

		when:
			def code = response.code()
			def text
			try {
				text = response.text()
			} catch (SocketTimeoutException ex) {
				text = ex.message
			}

		then:
			code == (attempts == 1 ? 201 : 200)
			text == (attempts == 1 ? 'partial reply' : 'done')
			waits == (attempts == 1 ? [] : [1])

		where:
			idempotentMethod | policy                | attempts
			false            | new AutomaticRetry()  | 1
			false            | new FullRetry()       | 2
			true             | new BeforeSendRetry() | 1
			true             | new AutomaticRetry()  | 2
	}

	def 'body=false preserves the decision about server errors'() {
		given:
			def request = Mock(HttpRequest)
			def status = new HttpResponse.CustomResponse(502, new ByteArrayInputStream(new byte[0]),
				true, new IOException('gateway'))
			def ok = new HttpResponse.CustomResponse(200, new ByteArrayInputStream('done'.bytes))

		when:
			def result = new Retry(request, policy, 2, { n, max -> }, false).connect()

		then:
			attempts * request.connect() >>> [status, ok]
			result.is(attempts == 1 ? status : ok)

		where:
			policy               | attempts
			new AutomaticRetry() | 1
			new FullRetry()      | 2
	}

	def 'a custom retry policy receives the original request and the response'() {
		given:
			def request = Mock(HttpRequest)
			def policy = Mock(RetryPolicy)
			def busy = new HttpResponse.CustomResponse(429, new ByteArrayInputStream(new byte[0]),
				true, new IOException('busy'))
			def ok = new HttpResponse.CustomResponse(200, new ByteArrayInputStream('done'.bytes))

		when:
			def result = new Retry(request, policy, 2, { n, max -> }).connect()

		then:
			2 * request.connect() >>> [busy, ok]
			1 * policy.retry(request, busy) >> true
			1 * policy.retryResponse(request) >> false
			result.is(ok)
	}

	private static final class FailAt extends URLStreamHandler {
		private final String phase
		int attempts

		FailAt(String phase) { this.phase = phase }

		@Override
		protected URLConnection openConnection(URL url) { throw new AssertionError() }

		@Override
		protected URLConnection openConnection(URL url, Proxy proxy) {
			attempts++
			String step = phase
			return new HttpURLConnection(url) {
				@Override void connect() {
					if (step == 'connect') throw new SocketTimeoutException(step)
				}
				@Override OutputStream getOutputStream() {
					if (step == 'output') throw new SocketTimeoutException(step)
					return new ByteArrayOutputStream()
				}
				@Override int getResponseCode() { throw new SocketTimeoutException(step) }
				@Override void disconnect() {}
				@Override boolean usingProxy() { false }
			}
		}
	}
}
