package it.grational.test

import it.grational.http.request.Get
import it.grational.proxy.HttpAuthProxy

/** Run in a fresh VM because the JDK caches proxy credentials and tunnel policy globally. */
class ProxyProbe {
	static void main(String[] args) {
		def proxy = new HttpAuthProxy(
			host: '127.0.0.1', port: args[0].toInteger(),
			username: 'proxy-user', password: 'proxy-pass'
		)
		def response = new Get(
			url: new URI(args[1]).toURL(),
			proxy: proxy,
			connectTimeout: 5000,
			readTimeout: 5000
		).withBasicAuth('origin-user', 'origin-pass').connect()

		assert response.code() == 200
		assert response.text() == 'from origin'
	}
}
