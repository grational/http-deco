package it.grational.http.request

import com.github.tomakehurst.wiremock.WireMockServer
import it.grational.cache.CacheFile
import it.grational.compression.Gzip
import spock.lang.Specification
import spock.lang.TempDir
import java.time.Duration
import static com.github.tomakehurst.wiremock.client.WireMock.*
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options

/** Runs in a separate process with the Redis driver removed from the runtime classpath. */
class WithoutRedisISpec extends Specification {
	@TempDir File directory

	def 'scripts can use binary uploads, JSON, retries and a compressed file cache without Jedis'() {
		given:
			def server = new WireMockServer(options().bindAddress('127.0.0.1').dynamicPort())
			server.start()
			def target = new URI(server.baseUrl() + '/data').toURL()
			byte[] data = [0, -1, 21, 64, 13, 10]
			server.stubFor(get('/data').willReturn(ok().withBody(data).withHeader('X-Value', 'cached')))
			server.stubFor(post('/data').withRequestBody(binaryEqualTo(data)).willReturn(ok().withBody(data)))
			server.stubFor(put('/data').withRequestBody(binaryEqualTo(data)).willReturn(ok().withBody(data)))
			server.stubFor(post('/data').withRequestBody(equalToJson('{"value":42}')).willReturn(okJson('{"value":42}')))
			def file = new File(directory, 'content.gz')
			def storage = new CacheFile(file, new Gzip())
			def cached = new Cache(new Retry(new Get(url: target, proxy: Proxy.NO_PROXY)), storage, Duration.ofMinutes(1))

		when:
			Class.forName('redis.clients.jedis.commands.JedisCommands')
		then:
			thrown(ClassNotFoundException)
			cached.connect().bytes() == data
			cached.connect().header('x-value') == 'cached'
			cached.connect().bytes() == data
			new Post(url: target, body: data, proxy: Proxy.NO_PROXY).connect().bytes() == data
			new Put(url: target, body: data, proxy: Proxy.NO_PROXY).connect().bytes() == data
			new JsonPost(url: target, map: [value: 42], proxy: Proxy.NO_PROXY).connect().jsonObject(Map).value == 42
			server.verify(1, getRequestedFor(urlEqualTo('/data')))
			server.allServeEvents.size() == 4
		cleanup:
			server?.stop()
	}
}
