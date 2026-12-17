import com.sun.net.httpserver.HttpServer;
import groovy.lang.GroovySystem;
import it.grational.http.request.BeforeSendRetry;
import it.grational.http.request.FullRetry;
import it.grational.http.request.Post;
import it.grational.http.request.Retry;
import it.grational.http.request.RetryPolicy;
import it.grational.http.request.Put;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.net.URL;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public final class Consumer {
	public static void main(String[] args) throws Exception {
		if (!GroovySystem.getVersion().equals(args[0]))
			throw new AssertionError("Unexpected Groovy " + GroovySystem.getVersion());

		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			try {
				exchange.sendResponseHeaders(200, 0);
				int value;
				while ((value = exchange.getRequestBody().read()) != -1)
					exchange.getResponseBody().write(value);
			} finally {
				exchange.close();
			}
		});
		server.start();
		try {
			URL url = new URI("http://127.0.0.1:" + server.getAddress().getPort() + "/").toURL();
			// A second positional overload would break these Java calls at compile time.
			new Post(url, null, Collections.emptyMap(), null);
			new Put(url, null, Collections.emptyMap(), null);

			byte[] body = {0, 1, 127, -128, -1};
			Map<String, Object> params = new HashMap<>();
			params.put("url", url);
			params.put("body", body);
			params.put("proxy", Proxy.NO_PROXY);
			params.put("connectTimeout", 3000);
			params.put("readTimeout", 3000);
			if (!Arrays.equals(body, new Post(params).connect().bytes()) ||
				!Arrays.equals(body, new Put(params).connect().bytes()))
				throw new AssertionError("Binary round trip failed");
			Post post = new Post(params);
			Put put = new Put(params);
			RetryPolicy policy = new FullRetry();
			if (post.idempotent() || !put.idempotent() ||
				!Arrays.equals(body, new Retry(post).connect().bytes()) ||
				!Arrays.equals(body, new Retry(post, policy).connect().bytes()) ||
				!Arrays.equals(body, new Retry(put, new BeforeSendRetry()).connect().bytes()))
				throw new AssertionError("Unexpected retry behavior");
			System.out.println("Java " + System.getProperty("java.version") + ", Groovy " + GroovySystem.getVersion());
		} finally {
			server.stop(0);
		}
	}
}
