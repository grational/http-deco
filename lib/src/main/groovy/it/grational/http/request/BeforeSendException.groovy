package it.grational.http.request

/** Opening the transport failed before the application request could be sent. */
final class BeforeSendException extends IOException {
	BeforeSendException(IOException cause) {
		super(cause)
	}
}
