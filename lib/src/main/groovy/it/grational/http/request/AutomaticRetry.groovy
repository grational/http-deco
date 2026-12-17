package it.grational.http.request

import it.grational.http.response.HttpResponse
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** Replay only idempotent operations once transmission may have started. */
class AutomaticRetry implements RetryPolicy {
	protected boolean mayReplay(HttpRequest request) {
		return request.idempotent()
	}

	@Override
	boolean retry(HttpRequest request, IOException failure) {
		if (failure instanceof BeforeSendException)
			return failure.cause instanceof ConnectException ||
				failure.cause instanceof NoRouteToHostException ||
				failure.cause instanceof UnknownHostException ||
				failure.cause instanceof SocketTimeoutException

		if (failure instanceof InterruptedIOException && !(failure instanceof SocketTimeoutException))
			return false

		return mayReplay(request) &&
			!(failure instanceof SSLHandshakeException) &&
			!(failure instanceof SSLPeerUnverifiedException) &&
			!(failure instanceof ProtocolException) &&
			!(failure instanceof HttpRetryException)
	}

	@Override
	boolean retry(HttpRequest request, HttpResponse response) {
		int code = response.code()
		return mayReplay(request) && (code in 500..<600 || code in [301, 302, 307, 308])
	}

	@Override
	boolean retryResponse(HttpRequest request) {
		return mayReplay(request)
	}
}
