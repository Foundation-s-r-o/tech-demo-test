package sk.foundation.techdemo.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class AttemptLimiterTest {

	private final MutableClock clock = new MutableClock(Instant.parse("2026-12-02T10:00:00Z"));
	private final AttemptLimiter limiter = new AttemptLimiter(2, Duration.ofMinutes(15), clock);

	@Test
	void blocksAfterTheLimitUntilTheWindowEnds() {
		// given / when
		assertTrue(limiter.tryAcquire("10.0.0.1").isEmpty());
		assertTrue(limiter.tryAcquire("10.0.0.1").isEmpty());
		clock.advance(Duration.ofMinutes(5));

		// then: the third attempt waits for the rest of the window
		assertEquals(Duration.ofMinutes(10), limiter.tryAcquire("10.0.0.1").orElseThrow());
		assertTrue(limiter.tryAcquire("10.0.0.2").isEmpty(), "other keys are independent");

		clock.advance(Duration.ofMinutes(10));
		assertTrue(limiter.tryAcquire("10.0.0.1").isEmpty(), "a new window starts");
	}

	/** A clock that the test moves forward. */
	private static final class MutableClock extends Clock {
		private Instant now;

		MutableClock(Instant start) {
			this.now = start;
		}

		void advance(Duration duration) {
			now = now.plus(duration);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	}
}
