package it.grational.test

import it.grational.http.request.Get
import it.grational.http.request.Post
import it.grational.http.request.Patch
import it.grational.http.request.Redirections
import it.grational.http.request.Retry
import it.grational.proxy.HttpAuthProxy

import java.util.concurrent.Callable
import java.util.concurrent.Executors

import static java.net.Authenticator.RequestorType.PROXY
import static java.net.Authenticator.RequestorType.SERVER
import static java.util.concurrent.TimeUnit.SECONDS

/** Isolate Java 8's default authenticator, the tunnel policy and the temporary trust store. */
class ProxyProbe {
	static void main(String[] args) {
		def policy = 'jdk.http.auth.tunneling.disabledSchemes'
		def initial = System.getProperty(policy)
		def plainPolicy = 'jdk.http.auth.proxying.disabledSchemes'
		def plainInitial = System.getProperty(plainPolicy)
		def port = args[0].toInteger()
		def url = args[1]
		def mode = args[2]
		def application = new Authenticator() {
			@Override
			protected PasswordAuthentication getPasswordAuthentication() {
				return new PasswordAuthentication('application', new char[0])
			}
		}
		Authenticator.setDefault(application)
		def proxy = new HttpAuthProxy(
			host: '127.0.0.1', port: port,
			username: 'proxy-user', password: 'proxy-pass'
		)
		assert user(port, PROXY) == 'application'

		boolean patch = mode.startsWith('patch-')
		if (patch) mode = mode.substring(6)
		boolean upload = mode.startsWith('post-')
		if (upload)
			mode = mode.substring(5)
		if (mode == 'concurrent') {
			concurrent(url, proxy, upload)
		} else {
			Proxy route = mode == 'direct' ? Proxy.NO_PROXY : proxy
			if (mode in ['environment', 'excluded'])
				route = null
			try {
				if (patch) {
					def result = new Patch(url: url, proxy: route, body: [0, -1, 42] as byte[],
						connectTimeout: 5000, readTimeout: 10000).connect()
					assert result.code() == 200
					assert result.text() == 'from origin'
				} else if (upload)
					send(url, route, mode)
				else
					fetch(url, route)
				assert mode != 'blocked'
			} catch (IOException ex) {
				assert mode == 'blocked'
				assert ex.message.contains('407')
			}
		}

		assert System.getProperty(policy) == initial
		assert System.getProperty(plainPolicy) == plainInitial
		if (System.getProperty('java.specification.version') != '1.8') {
			assert Authenticator.getDefault().is(application)
		} else if (mode == 'direct' || (upload && url.startsWith('http:') && mode != 'redirect')) {
			assert user(port, PROXY) == 'application'
		} else {
			assert user(port, PROXY) == 'proxy-user'
			assert user(port, SERVER) == null
			assert user(port + 1, PROXY) == null
			assert user(port, PROXY, 'other.invalid') == null
		}
	}

	private static String user(int port, Authenticator.RequestorType type, String host = '127.0.0.1') {
		Authenticator.requestPasswordAuthentication(
			host, InetAddress.loopbackAddress, port, 'http', 'test', 'basic', null, type
		)?.userName
	}

	private static void concurrent(String url, Proxy proxy, boolean upload) {
		def pool = Executors.newFixedThreadPool(2)
		try {
			def call = { String path, Proxy route ->
				if (upload)
					send(url + path, route, 'concurrent')
				else
					fetch(url + path, route)
			}
			def first = pool.submit({ call('/first', proxy) } as Callable)
			def second = pool.submit({ call('/second', null) } as Callable)
			first.get(15, SECONDS)
			second.get(15, SECONDS)
		} finally {
			pool.shutdownNow()
		}
	}

	private static void send(String url, Proxy proxy, String mode) {
		def upload = new Post(
			url: new URI(url).toURL(), proxy: proxy, body: [0, -1, 42] as byte[],
			connectTimeout: 5000, readTimeout: 10000
		).withBasicAuth('origin-user', 'origin-pass')
		def response = new Redirections(new Retry(upload)).connect()
		assert !upload.toString().contains('Proxy-Authorization')
		if (mode in ['wrong', 'disabled']) {
			assert response.code() == 407
		} else {
			assert response.code() == 200
			assert response.text() == 'from origin'
		}
	}

	private static void fetch(String url, Proxy proxy) {
		def response = new Get(
			url: new URI(url).toURL(), proxy: proxy,
			connectTimeout: 5000, readTimeout: 10000
		).withBasicAuth('origin-user', 'origin-pass').connect()
		assert response.code() == 200
		assert response.text() == 'from origin'
	}
}
