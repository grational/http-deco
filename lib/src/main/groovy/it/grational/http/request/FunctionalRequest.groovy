package it.grational.http.request

/**
 * FunctionalRequest
 * This class is not instantiable since it requires some members to be defined.
 * The subclasses Cache/Retry/Redirections define what is needed and they
 * are, therefore, instantiable.
 */
abstract class FunctionalRequest implements Preparable, Cloneable {

	protected HttpRequest origin

	@Override
	PreparedRequest prepare() {
		return origin instanceof Preparable ? origin.prepare() : null
	}

	@groovy.transform.CompileStatic
	protected FunctionalRequest copyForRedirect() {
		return (FunctionalRequest) super.clone()
	}

	@Override
	@groovy.transform.CompileStatic
	HttpRequest withPrepared(PreparedRequest request) {
		FunctionalRequest copy = copyForRedirect()
		copy.@origin = ((Preparable) origin).withPrepared(request)
		return copy
	}

	@Override
	boolean idempotent() {
		return origin.idempotent()
	}

	@Override
	public HttpRequest withHeader(String key, String value) {
		this.origin.withHeader(key, value)
		return this
	}

	@Override
	public HttpRequest withCookie(String key, String value) {
		this.origin.withCookie(key, value)
		return this
	}

	@Override
	public HttpRequest withParameter(String key, def value) {
		this.origin.withParameter(key, value)
		return this
	}

	@Override
	public HttpRequest withBasicAuth(String username, String password) {
		this.origin.withBasicAuth(username, password)
		return this
	}

	@Override
	public HttpRequest withEncodedBasicAuth(String username, String password) {
		this.origin.withEncodedBasicAuth(username, password)
		return this
	}

	protected HttpRequest withURL(URL url) {
		this.origin.withURL(url)
		return this
	}

	@Override
	public String toString() {
		this.origin.toString()
	}

}
