package it.grational.http.request;

import it.grational.http.response.HttpResponse;
import it.grational.http.response.StoredResponse;
import it.grational.proxy.BasicProxyAuthentication;
import it.grational.proxy.ProxyAuthentication;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.*;
import java.net.http.HttpClient;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/** Java 11+ transport. Redirect and replay decisions belong to request decorators. */
public final class HttpClientTransport implements Transport {
	@Override
	public HttpResponse send(PreparedRequest request) throws IOException {
		Map<?, ?> options = request.options();
		Proxy route = request.proxy();
		String retry = System.getProperty("jdk.httpclient.enableAllMethodRetry", "false");
		if ((retry.isEmpty() || Boolean.parseBoolean(retry)) &&
				!("GET".equals(request.method()) || "HEAD".equals(request.method())))
			throw new UnsupportedOperationException("Disable jdk.httpclient.enableAllMethodRetry before using uploads");
		if (route.type() == Proxy.Type.SOCKS)
			throw new UnsupportedOperationException("HttpClientTransport does not support SOCKS proxies");
		if (Boolean.TRUE.equals(options.get("insecure")))
			throw new UnsupportedOperationException("Use a trusted certificate or UrlConnectionTransport");
		if (options.containsKey("allowUserInteraction") || options.containsKey("useCaches"))
			throw new UnsupportedOperationException("allowUserInteraction and useCaches require UrlConnectionTransport");

		HttpClient.Builder client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
			.followRedirects(HttpClient.Redirect.NEVER).proxy(ProxySelector.of((InetSocketAddress) route.address()));
		TrustedCertificate trust = (TrustedCertificate) options.get("trust");
		if (trust != null) client.sslContext(trust.context());
		int connect = timeout(options, "connectTimeout");
		if (connect > 0) client.connectTimeout(Duration.ofMillis(connect));
		CookieHandler cookies = CookieHandler.getDefault();
		if (cookies != null) client.cookieHandler(cookies);

		byte[] body = request.body();
		var message = java.net.http.HttpRequest.newBuilder(URI.create(request.url().toExternalForm()))
			.method(request.method(), body == null ? BodyPublishers.noBody() : BodyPublishers.ofByteArray(body));
		request.headers().forEach((name, value) -> {
			// The client derives Host and framing from the destination and actual bytes.
			if (!name.equalsIgnoreCase("Host") && !name.equalsIgnoreCase("Content-Length")
					&& !name.equalsIgnoreCase("Proxy-Authorization"))
				message.header(name, value);
		});
		if (route instanceof ProxyAuthentication) {
			if ("https".equals(request.url().getProtocol())) {
				if (request.headers().containsKey("Authorization"))
					throw new UnsupportedOperationException("Use UrlConnectionTransport for dual authentication over CONNECT");
				client.authenticator(((ProxyAuthentication) route).authenticator());
			} else if (route instanceof BasicProxyAuthentication && BasicProxyAuthentication.allowed()) {
				message.header("Proxy-Authorization", ((BasicProxyAuthentication) route).basicAuthorization());
			} else {
				throw new UnsupportedOperationException("Plain HTTP proxy requires enabled preemptive Basic authentication");
			}
		}

		int read = timeout(options, "readTimeout");
		if (read > 0) message.timeout(Duration.ofMillis(read));
		var pending = client.build().sendAsync(message.build(), BodyHandlers.ofByteArray());
		try {
			var reply = read > 0 ? pending.get(read, TimeUnit.MILLISECONDS) : pending.get();
			Map<String, List<String>> headers = new LinkedHashMap<>();
			reply.headers().map().forEach((name, values) -> {
				List<String> recentFirst = new ArrayList<>(values);
				Collections.reverse(recentFirst);
				headers.put(name, recentFirst);
			});
			return new StoredResponse(reply.uri().toURL(), reply.statusCode(), headers, reply.body());
		} catch (InterruptedException interrupted) {
			pending.cancel(true);
			Thread.currentThread().interrupt();
			throw new InterruptedIOException("HTTP exchange interrupted");
		} catch (TimeoutException timeout) {
			pending.cancel(true);
			throw new HttpTimeoutException("HTTP exchange timed out");
		} catch (ExecutionException failed) {
			// No separate connect callback: never label an ambiguous failure as pre-send.
			Throwable cause = failed.getCause();
			if (cause instanceof IOException) throw (IOException) cause;
			if (cause instanceof RuntimeException) throw (RuntimeException) cause;
			throw new IOException(cause);
		}
	}

	private static int timeout(Map<?, ?> options, String name) {
		Integer value = (Integer) options.get(name);
		return value == null ? 0 : value;
	}
}
