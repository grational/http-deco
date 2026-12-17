package it.grational.http.request

/** Only transient failures known to precede transmission qualify. */
final class BeforeSendRetry extends AutomaticRetry {
	@Override
	protected boolean mayReplay(HttpRequest request) {
		return false
	}
}
