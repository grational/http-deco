package it.grational.proxy

import groovy.transform.CompileStatic

/**
 * Java 9+ authenticates each connection independently. On Java 8, connect()
 * replaces the process-wide authenticator. Use one stable proxy identity per
 * process because Java 8 can reuse credentials even across sequential requests.
 */
@CompileStatic
class HttpAuthProxy extends HttpProxy implements ProxyAuthentication {
	private final Authenticator credentials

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
