package it.grational.http.request

import java.time.Duration
import static java.net.HttpURLConnection.*

import it.grational.cache.CacheContainer
import it.grational.http.response.Response
import it.grational.http.response.HttpResponse

/*
 * NOTE: the cache container should not be valid
 * if it is empty to make the cache to work properly
 */
class Cache extends FunctionalRequest {

	private final CacheContainer cacheContainer
	private final Duration leaseTime
	private final Closure missOperation
	private final Boolean missOpBefore
	private final Boolean cacheErrors
	private final String separator = '\n'

	Cache (
		HttpRequest org,
		CacheContainer cc,
		Duration lt,
		Closure mos = {},
		Boolean mosBefore = false,
		Boolean ce = false
	) {
		this.origin = org
		this.cacheContainer = cc
		this.leaseTime = lt
		this.missOperation = mos
		this.missOpBefore = mosBefore
		this.cacheErrors = ce
	}

	@Override
	public HttpResponse connect() {
		HttpResponse response
		if ( this.cacheContainer.valid(this.leaseTime) ) {
			response = this.cachedResponse()
		} else {
			if ( this.missOpBefore )
				this.missOperation()

			response = this.origin.connect()

			// A later cache write or callback can fail before sending its own request.
			// That failure says nothing about the request we just completed.
			try {
				// The cache format has no headers, so it cannot represent Location.
				if (!(response.code() in 300..<400) && (!response.error() || cacheErrors)) {
					cacheContainer.write(joinedResponse(response))
					response = cachedResponse()
				}

				if (!missOpBefore)
					missOperation()
			} catch (BeforeSendException failure) {
				throw failure.cause
			}
		}

		return response
	}

	private HttpResponse cachedResponse() {
		List cacheLines = this.cacheLines()
		return new HttpResponse.CustomResponse (
			this.cachedCode(cacheLines),
			this.cachedContent(cacheLines)
		)
	}

	private List<String> cacheLines() {
		this.cacheContainer
			.content()
			.readLines()
	}

	private Integer cachedCode(List lines) {
		lines.first() as Integer
	}

	private ByteArrayInputStream cachedContent(List lines) {
		new ByteArrayInputStream (
			lines.drop(1).join(this.separator).getBytes()
		)
	}

	private String joinedResponse(HttpResponse response) {
		String.join (
			this.separator,
			response.code() as String,
			response.text()
		)
	}

}
