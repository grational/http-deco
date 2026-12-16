package it.grational.proxy

import groovy.transform.CompileStatic

@CompileStatic
class ProxyAuthentication {

	static void enable(String username, String password, Proxy proxy = null) {
		// The JDK reads this property when it initializes HTTP tunneling.
		if (proxy?.type() != Proxy.Type.SOCKS)
			System.getProperties().putIfAbsent('jdk.http.auth.tunneling.disabledSchemes', '')
		Authenticator.setDefault(new Credentials(username, password, proxy))
	}

	private static final class Credentials extends Authenticator {
		private final PasswordAuthentication credentials
		private final InetSocketAddress endpoint
		private final boolean socks

		Credentials(String username, String password, Proxy proxy) {
			credentials = new PasswordAuthentication(username, password.toCharArray())
			endpoint = (InetSocketAddress) proxy?.address()
			socks = proxy?.type() == Proxy.Type.SOCKS
		}

		@Override
		protected PasswordAuthentication getPasswordAuthentication() {
			// Java reports SOCKS5 challenges through the overload without a requestor type.
			if (socks ? requestingProtocol != 'SOCKS5' : requestorType != RequestorType.PROXY)
				return null
			if (endpoint != null && (requestingPort != endpoint.port ||
					!endpoint.hostString.equalsIgnoreCase(requestingHost)))
				return null
			return credentials
		}
	}
}
