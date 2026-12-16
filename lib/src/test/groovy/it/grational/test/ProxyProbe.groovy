package it.grational.test

import it.grational.http.request.Get
import it.grational.proxy.HttpAuthProxy

/** The client process isolates Java's tunnel policy and the temporary trust store. */
class ProxyProbe {
	static void main(String[] args) {
		def policy = 'jdk.http.auth.tunneling.disabledSchemes'
		def initial = System.getProperty(policy)
		def mode = args[2]
		def route = mode == 'direct' ? Proxy.NO_PROXY : new HttpAuthProxy(
			host: '127.0.0.1', port: args[0].toInteger(),
			username: 'proxy-user', password: 'proxy-pass'
		)
		def request = new Get(
			url: new URI(args[1]).toURL(), proxy: route,
			connectTimeout: 5000, readTimeout: 5000
		).withBasicAuth('origin-user', 'origin-pass')

		try {
			def response = request.connect()
			assert mode != 'blocked'
			assert response.code() == 200
			assert response.text() == 'from origin'
		} catch (UnsupportedOperationException ex) {
			assert System.getProperty('java.specification.version') == '1.8'
			assert mode != 'direct'
			assert ex.message.contains('Java 9')
		} catch (IOException ex) {
			assert mode == 'blocked'
			assert ex.message.contains('407')
		}
		assert System.getProperty(policy) == initial
	}
}
