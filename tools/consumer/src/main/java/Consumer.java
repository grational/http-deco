import groovy.lang.GroovySystem;
import it.grational.http.request.Post;
import it.grational.http.request.Put;

import java.net.URI;
import java.net.URL;
import java.util.Collections;

public final class Consumer {
	public static void main(String[] args) throws Exception {
		if (!GroovySystem.getVersion().equals(args[0]))
			throw new AssertionError("Unexpected Groovy " + GroovySystem.getVersion());

		URL url = new URI("http://localhost/").toURL();
		// The compiler must be able to resolve the original positional null.
		new Post(url, null, Collections.emptyMap(), null);
		new Put(url, null, Collections.emptyMap(), null);
		System.out.println("Java " + System.getProperty("java.version") + ", Groovy " + GroovySystem.getVersion());
	}
}
