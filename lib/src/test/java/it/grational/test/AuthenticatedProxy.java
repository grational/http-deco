package it.grational.test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.concurrent.CopyOnWriteArrayList;

import wiremock.javax.servlet.ServletException;
import wiremock.javax.servlet.http.HttpServletRequest;
import wiremock.javax.servlet.http.HttpServletResponse;
import wiremock.org.eclipse.jetty.proxy.ConnectHandler;
import wiremock.org.eclipse.jetty.proxy.ProxyServlet;
import wiremock.org.eclipse.jetty.server.Request;
import wiremock.org.eclipse.jetty.server.Server;
import wiremock.org.eclipse.jetty.server.ServerConnector;
import wiremock.org.eclipse.jetty.servlet.ServletContextHandler;

/** Jetty, bundled with WireMock, consumes proxy credentials and can tunnel TLS. */
public final class AuthenticatedProxy extends ConnectHandler implements AutoCloseable {
	private final Server server = new Server(new InetSocketAddress("127.0.0.1", 0));
	private final int securePort;
	private final Function<String, String> expected;
	public final List<String> attempts = new CopyOnWriteArrayList<>();

	public AuthenticatedProxy(int port, int securePort, String expected) throws Exception {
		this(port, securePort, path -> expected);
	}

	public AuthenticatedProxy(int port, int securePort, Function<String, String> expected) throws Exception {
		this.securePort = securePort;
		this.expected = expected;
		ServletContextHandler context = new ServletContextHandler();
		context.addServlet(ProxyServlet.Transparent.class, "/*")
			.setInitParameter("proxyTo", "http://127.0.0.1:" + port);
		setHandler(context);
		server.setHandler(this);
		server.start();
	}

	public int port() {
		return ((ServerConnector) server.getConnectors()[0]).getLocalPort();
	}

	@Override
	public boolean validateDestination(String host, int port) {
		return "127.0.0.1".equals(host) && port == securePort;
	}

	@Override
	public void handle(String target, Request base, HttpServletRequest request, HttpServletResponse response)
			throws IOException, ServletException {
		String credentials = request.getHeader("Proxy-Authorization");
		String method = request.getMethod();
		if ("CONNECT".equals(method) && request.getHeader("Authorization") != null) {
			attempts.add("CONNECT leaked origin credentials");
			throw new ServletException("Origin credentials on CONNECT");
		}
		if (Collections.list(request.getHeaders("Proxy-Authorization")).size() > 1) {
			attempts.add(method + " duplicate proxy credentials");
			throw new ServletException("Duplicate proxy credentials");
		}
		if (!expected.apply(request.getRequestURI()).equals(credentials)) {
			attempts.add(method + (credentials == null ? " challenge" : " rejected"));
			base.setHandled(true);
			response.setHeader("Proxy-Authenticate", "Basic realm=\"test\"");
			response.setHeader("Connection", "close");
			response.setStatus(407);
			response.setContentLength(0);
			return;
		}
		attempts.add(method + " accepted");
		super.handle(target, base, request, response);
	}

	@Override
	public void close() throws Exception {
		server.stop();
	}
}
