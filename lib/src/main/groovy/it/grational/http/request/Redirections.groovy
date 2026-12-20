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
		PreparedRequest request = prepare()?.manual()
		if (request == null) return origin.connect()

		HttpRequest current = origin.withPrepared(request)
		HttpResponse response = current.connect()
		for (int hop = 0; hop < max; hop++) {
			int status = response.code()
			if (!(status in [301, 302, 303, 307, 308])) break
			if (status != 303 && !policy.retry(current, response)) break

			String location = response.header('Location')
			if (!location) break
			request = request.redirect(new URL(request.url(), location), status == 303)
			if (request == null) break
			current = origin.withPrepared(request)
			try {
				response = current.connect()
			} catch (BeforeSendException failure) {
				// The first operation has already completed. Do not retry it as unsent.
				throw failure.cause
			}
		}
		return response
	}
}
