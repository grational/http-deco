package it.grational.http.response

import groovy.transform.Memoized
import java.nio.charset.Charset
import static java.net.HttpURLConnection.*
import groovy.json.JsonSlurper

class Response extends HttpResponse.StandardResponse {
	private URLConnection connection
	private static final JsonSlurper js = new JsonSlurper()

	@Override
	Boolean error() {
		this.error || (this.code >= HTTP_BAD_REQUEST)
	}

	@Override
	Throwable exception() {
		Throwable result
		if ( this.exception ) {
			result = this.exception
		} else if ( this.error() ) {
			try {
				this.text(false)
				result = this.exception
			} catch (Exception te) {
				result = new IOException (
					"HTTP Error ${this.code ?: 'Unknown'}: Unable to read error details",
					te
				)
				this.exception = result
			}
		} else {
			throw new IllegalStateException (
				"No exception were been thrown at this moment!"
			)
		}
		return result
	}

	@Override
	URL url() {
		this.connection.getURL()
	}

	@Memoized
	@Override
	String text(Charset charset, Boolean exceptions) {
		new String(bytes(exceptions), charset)
	}

	@Memoized
	@Override
	byte[] bytes(Boolean exceptions) {
		byte[] body = this.openInput(exceptions).getBytes()
		if (connection instanceof HttpURLConnection && connection.requestMethod != 'HEAD' &&
				code >= 200 && !(code in [204, 205, 304]) && !connection.getHeaderField('Transfer-Encoding')) {
			long expected = connection.getHeaderFieldLong('Content-Length', -1L)
			if (expected >= 0 && expected != body.length)
				throw new EOFException("Expected ${expected} bytes, received ${body.length}")
		}
		return body
	}

	private InputStream openInput(Boolean exceptions) {
		InputStream result
		if ( exceptions ) {
			result = this.connection.inputStream 
		} else {
			try {
				result = this.connection.inputStream 
			} catch (IOException e) {
				if (code < HTTP_BAD_REQUEST) throw e
				this.error = true
				this.exception = e
				result = this.connection.errorStream ?: new ByteArrayInputStream(new byte[0])
			}
		}
		return result
	}

	@Override
	String header(String name) {
		this.connection.getHeaderField(name)
	}

	@Override
	HttpCookie cookie(String name) {
		for (entry in connection.headerFields.entrySet()) {
			if (!'Set-Cookie'.equalsIgnoreCase(entry.key) && !'Set-Cookie2'.equalsIgnoreCase(entry.key))
				continue
			for (String value in entry.value) {
				try {
					HttpCookie cookie = HttpCookie.parse(value).find { it.name == name }
					if (cookie) return cookie
				} catch (IllegalArgumentException ignored) {
					// A malformed cookie must not hide valid entries in other headers.
				}
			}
		}
		return null
	}

	@Override
	<T> T jsonObject(Class<T> type, Charset charset, Boolean exceptions) {
		js.parseText (
			this.text(charset, exceptions)
		).asType(type)
	}

	@Override
	String toString() {
		String r
		r  = "code: ${this.code}"
		r += "\nconnection: ${this.connection}"
		r += "\nerror: ${this.error}"
		r += "\nexception: ${this.exception}"
		return r
	}
}
