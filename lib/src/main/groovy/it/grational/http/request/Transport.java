package it.grational.http.request;

import it.grational.http.response.HttpResponse;
import java.io.IOException;

/** Send exactly one prepared message. Never replay a body implicitly. */
@FunctionalInterface
public interface Transport {
	HttpResponse send(PreparedRequest request) throws IOException;
}
