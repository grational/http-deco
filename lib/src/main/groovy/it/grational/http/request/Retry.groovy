package it.grational.http.request

import it.grational.http.response.HttpResponse
import it.grational.http.response.RetryResponse
import java.util.function.BiConsumer

class Retry extends FunctionalRequest {
	static final int DEFAULT_ATTEMPTS = 3
	private static final BiConsumer<Integer, Integer> WAIT = { attempt, total ->
		Thread.sleep(1000L * attempt)
	}

	private final int limit
	private final BiConsumer<Integer, Integer> waitOperation
	private final RetryPolicy policy
	private final boolean body

	Retry (
		HttpRequest origin,
		Integer retries = DEFAULT_ATTEMPTS,
		BiConsumer<Integer, Integer> delay = WAIT,
		boolean body = true
	) {
		this(origin, new AutomaticRetry(), retries, delay, body)
	}

	Retry (
		HttpRequest origin,
		RetryPolicy policy,
		Integer retries = DEFAULT_ATTEMPTS,
		BiConsumer<Integer, Integer> delay = WAIT,
		boolean body = true
	) {
		this.origin = Objects.requireNonNull(origin)
		this.policy = Objects.requireNonNull(policy)
		if (retries == null || retries < 1)
			throw new IllegalArgumentException('At least one attempt is required')
		this.limit = retries
		this.waitOperation = Objects.requireNonNull(delay)
		this.body = body
	}

	@Override
	HttpResponse connect() {
		def attempts = new Attempts(origin, policy, limit, waitOperation)
		def first = attempts.open()
		return body && !first.error() && policy.retryResponse(origin)
			? new RetryResponse(first, attempts.&reopen)
			: first
	}

	private static final class Attempts {
		private final HttpRequest request
		private final RetryPolicy policy
		private final int limit
		private final BiConsumer<Integer, Integer> delay
		private int used

		Attempts(HttpRequest request, RetryPolicy policy, int limit, BiConsumer<Integer, Integer> delay) {
			this.request = request
			this.policy = policy
			this.limit = limit
			this.delay = delay
		}

		HttpResponse open() {
			while (true) {
				used++
				HttpResponse response
				try {
					response = request.connect()
				} catch (IOException failure) {
					onFailure(failure)
					continue
				}
				if (!response.error() || !policy.retry(request, response))
					return response
				again(response.exception())
			}
		}

		HttpResponse reopen(IOException failure) {
			onFailure(failure)
			return open()
		}

		private void onFailure(IOException failure) {
			if (!policy.retry(request, failure))
				throw failure
			again(failure instanceof BeforeSendException ? failure.cause : failure)
		}

		private void again(Throwable failure) {
			if (used >= limit)
				throw new RuntimeException("Retry limit (${limit}) exceeded (${failure.class.simpleName})", failure)
			if (Thread.currentThread().isInterrupted())
				throw new InterruptedIOException('Retry interrupted')
			delay.accept(used, limit)
		}
	}
}
