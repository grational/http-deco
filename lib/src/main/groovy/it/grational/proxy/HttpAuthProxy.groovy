package it.grational.proxy

import groovy.transform.CompileStatic

/**
 * Java 9+ authenticates each connection independently. On Java 8, proxy
 * challenges require a process-wide authenticator. Plain HTTP uploads send
 * Basic directly, but Java 8 can still reuse cached credentials from other
 * requests. Keep one stable proxy identity per Java 8 process.
 */
@CompileStatic
class HttpAuthProxy extends HttpProxy implements BasicProxyAuthentication {
	private final Credentials credentials

	HttpAuthProxy(Map params) {
		super(params)
		credentials = new Credentials(
			(InetSocketAddress) address(), params.username as String, params.password as String
		)
	}

	@Override
	Authenticator authenticator() {
		return credentials
	}

	@Override
	String basicAuthorization() {
		PasswordAuthentication auth = credentials.password
		String pair = auth.userName + ':' + new String(auth.password)
		return 'Basic ' + Base64.encoder.encodeToString(pair.getBytes('ISO-8859-1'))
	}

	private static final class Credentials extends Authenticator {
		private final InetSocketAddress endpoint
		private final PasswordAuthentication password

		Credentials(InetSocketAddress endpoint, String username, String password) {
			this.endpoint = endpoint
			this.password = new PasswordAuthentication(username, password.toCharArray())
		}

		@Override
		protected PasswordAuthentication getPasswordAuthentication() {
			if (requestorType != RequestorType.PROXY || requestingPort != endpoint.port ||
					!endpoint.hostString.equalsIgnoreCase(requestingHost))
				return null
			return password
		}
	}
}
