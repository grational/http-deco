package it.grational.http.request

/** The caller guarantees that repeating this operation is safe. */
final class FullRetry extends AutomaticRetry {
	@Override
	protected boolean mayReplay(HttpRequest request) {
		return true
	}
}
