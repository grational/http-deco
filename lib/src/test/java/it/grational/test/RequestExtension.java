package it.grational.test;

import it.grational.http.request.FunctionalRequest;
import it.grational.http.request.HttpRequest;
import it.grational.http.request.StandardRequest;
import it.grational.http.response.HttpResponse;
import java.net.URL;
import java.util.Collections;
import java.util.LinkedHashMap;

/** Compile against the protected extension points available in 6.0.0, outside the request package. */
public final class RequestExtension extends StandardRequest {
	public RequestExtension(URL address) {
		url = address;
		method = "POST";
		parameters = new LinkedHashMap<>();
		assignBody(Collections.singletonMap("body", new byte[] {1, 2, 3}));
		withHeader("Content-Type", "application/octet-stream");
	}

	public RequestExtension asGet() {
		RequestExtension copy = (RequestExtension) copyForRedirect();
		copy.method = "GET";
		copy.clearBody();
		return copy;
	}

	public static final class Decorator extends FunctionalRequest {
		public Decorator(HttpRequest request) {
			origin = request;
		}

		public FunctionalRequest copy() {
			return copyForRedirect();
		}

		@Override
		public HttpResponse connect() {
			return origin.connect();
		}
	}
}
