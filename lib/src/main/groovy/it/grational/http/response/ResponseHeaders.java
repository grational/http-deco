package it.grational.http.response;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Custom responses can opt into lossless header storage without breaking older implementations. */
public interface ResponseHeaders {
	default Map<String, List<String>> headers() {
		return Collections.emptyMap();
	}
}
