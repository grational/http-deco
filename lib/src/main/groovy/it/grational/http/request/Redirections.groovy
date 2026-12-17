package it.grational.http.request

import it.grational.http.response.HttpResponse

class Redirections extends FunctionalRequest {
	private final Integer max
	private final RetryPolicy policy

	Redirections(HttpRequest origin, Integer max = 3) {
		this(origin, new AutomaticRetry(), max)
	}

	Redirections(HttpRequest origin, RetryPolicy policy, Integer max = 3) {
		this.origin = Objects.requireNonNull(origin)
		this.policy = Objects.requireNonNull(policy)
		this.max = max
	}

	@Override
	HttpResponse connect() {
		HttpRequest current = copyOf(origin)
		StandardRequest request = destination(current)
		if (request == null)
			return origin.connect()

		HttpResponse response = current.connect()
		for (int hop = 0; hop < max; hop++) {
			int status = response.code()
			if (!(status in [301, 302, 303, 307, 308]))
				break
			if (status != 303 && !policy.retry(current, response))
				break

			String location = response.header('Location')
			if (!location)
				break
			URL target = new URL(request.url, location)
			if (!(target.protocol in ['http', 'https']) ||
					(request.url.protocol == 'https' && target.protocol == 'http'))
				break

			if (!sameOrigin(request.url, target)) {
				// Never forward a payload, credentials or a signature to a different origin.
				if (target.userInfo || (status != 303 && !(request.method in ['GET', 'HEAD'])) ||
						request.parameters.headers?.keySet()?.any { it.equalsIgnoreCase('X-Amz-Date') })
					break
				request.parameters.headers = [:]
				request.parameters.cookies = [:]
			}
			if (status == 303) {
				if (request.method != 'HEAD')
					request.method = 'GET'
				request.clearBody()
			}
			request.withURL(target)
			try {
				response = current.connect()
			} catch (BeforeSendException failure) {
				// The first operation has already completed. Do not retry it as unsent.
				throw failure.cause
			}
		}
		return response
	}

	// Keep every decorator and isolate the changing method, headers and URL per connect().
	private static HttpRequest copyOf(HttpRequest request) {
		if (request instanceof FunctionalRequest) {
			def copy = request.copyForRedirect()
			copy.origin = copyOf(request.origin)
			return copy
		}
		return request instanceof StandardRequest ? request.copyForRedirect() : request
	}

	private static StandardRequest destination(HttpRequest request) {
		while (request instanceof FunctionalRequest)
			request = request.origin
		return request instanceof StandardRequest ? request : null
	}

	private static boolean sameOrigin(URL first, URL second) {
		first.protocol == second.protocol && first.host.equalsIgnoreCase(second.host) &&
			(first.port < 0 ? first.defaultPort : first.port) == (second.port < 0 ? second.defaultPort : second.port)
	}
}
