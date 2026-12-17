package it.grational.http.request

import it.grational.http.response.HttpResponse

/** Retry owns the delay and the total attempt count for each connect(). */
interface RetryPolicy {
	/** An unmarked I/O failure may have happened after the server acted. */
	boolean retry(HttpRequest request, IOException failure)

	/** Retry asks about errors. Redirections asks about method-preserving redirects. */
	boolean retry(HttpRequest request, HttpResponse response)

	/** Allow RetryResponse to reopen a request after an incomplete read. */
	boolean retryResponse(HttpRequest request)
}
