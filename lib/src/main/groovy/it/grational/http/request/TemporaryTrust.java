package it.grational.http.request;

import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import javax.net.ssl.SSLHandshakeException;

/** The exception expires at a fixed instant, even when reused by another request or retry. */
public final class TemporaryTrust extends TrustedCertificate {
	private final Instant deadline;
	private final Clock clock;

	public TemporaryTrust(X509Certificate certificate, Duration duration) {
		this(certificate, duration, Clock.systemUTC());
	}

	TemporaryTrust(X509Certificate certificate, Duration duration, Clock clock) {
		super(certificate);
		if (duration.isNegative() || duration.isZero())
			throw new IllegalArgumentException("Trust duration must be positive");
		this.clock = clock;
		this.deadline = clock.instant().plus(duration);
	}

	@Override
	void checkDeadline() throws SSLHandshakeException {
		if (!clock.instant().isBefore(deadline))
			throw new SSLHandshakeException("Temporary certificate trust expired");
	}
}
