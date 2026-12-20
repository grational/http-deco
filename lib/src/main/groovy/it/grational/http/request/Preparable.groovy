package it.grational.http.request

/** Optional protocol for decorators that need to rebind an immutable request. */
interface Preparable extends HttpRequest {
	PreparedRequest prepare()
	HttpRequest withPrepared(PreparedRequest request)
}
