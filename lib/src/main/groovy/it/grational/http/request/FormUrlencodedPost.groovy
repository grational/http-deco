package it.grational.http.request

import java.nio.charset.Charset
import it.grational.http.shared.Constants

class FormUrlencodedPost extends Post {
	FormUrlencodedPost(Map params) {
		super(new ValidParameters(params, ['form']))
		this.body = encodeFormParams(params.form ?: [:], this.charset)
		this.parameters.headers = (parameters.headers ?: [:]) + ['Content-Type': 'application/x-www-form-urlencoded']
	}

	FormUrlencodedPost(URL url, Map form, Map params, Proxy proxy) {
		this([url: url, form: form, parameters: params, proxy: proxy])
	}

	FormUrlencodedPost(URL url, Map form = [:]) {
		this(url, form, [:], null)
	}

	public HttpRequest withFormParam (
		String key,
		String value
	) {
		this.body = encodeFormParams (
			[ (key): value ],
			this.charset,
			this.body
		)
		return this
	}

	private static String encodeFormParams (
		Map form,
		Charset charset,
		String seed = ''
	) {
		form.inject(seed) { acc, k, v ->
			acc += "${acc ? '&' : ''}${URLEncoder.encode(k as String, charset.name())}=${URLEncoder.encode(v as String, charset.name())}"
		}
	}

}
