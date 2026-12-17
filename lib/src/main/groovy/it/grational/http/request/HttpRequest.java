package it.grational.http.request;

import it.grational.http.response.HttpResponse;

public interface HttpRequest {
	HttpResponse connect();
	HttpRequest withHeader(String key, String value);
	HttpRequest withCookie(String key, String value);
	HttpRequest withParameter(String key, Object value);
	HttpRequest withBasicAuth(String username, String password);
	HttpRequest withEncodedBasicAuth(String username, String password);

	/** An unknown request must opt in before it can be replayed automatically. */
	default boolean idempotent() {
		return false;
	}
}
