package it.grational.proxy

/** Credentials for the connection opened through this proxy. */
interface ProxyAuthentication {
	Authenticator authenticator()
}
