package it.grational.http.request;

import it.grational.http.response.HttpResponse;
import java.io.IOException;

/** Java 8 entry point. Java 11 and later use the versioned implementation in this archive. */
public final class HttpClientTransport implements Transport {
	@Override
	public HttpResponse send(PreparedRequest request) throws IOException {
		throw new UnsupportedOperationException("HttpClientTransport requires Java 11 or later");
	}
}
