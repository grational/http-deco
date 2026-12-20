package it.grational.http.request

import java.time.Duration
import static java.net.HttpURLConnection.*

import it.grational.cache.CacheContainer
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
			response = CachedResponse.decode(cacheContainer.content())
		} else {
			if ( this.missOpBefore )
				this.missOperation()

			response = this.origin.connect()

			// A later cache write or callback can fail before sending its own request.
			// That failure says nothing about the request we just completed.
			try {
				// A redirect is an intermediate step, never a cache hit for its destination.
				if (!(response.code() in 300..<400) && (!response.error() || cacheErrors)) {
					String entry = CachedResponse.encode(response)
					cacheContainer.write(entry)
					response = CachedResponse.decode(entry)
				}

				if (!missOpBefore)
					missOperation()
			} catch (BeforeSendException failure) {
				throw failure.cause
			}
		}

		return response
	}
}
