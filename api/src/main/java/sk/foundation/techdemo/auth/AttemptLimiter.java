package sk.foundation.techdemo.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fixed-window attempt counter per key (an account or a source address). It is in memory, so the
 * limits hold per application instance; a clustered deployment needs a shared store (TASKS.md
 * task 44).
 */
public class AttemptLimiter {

	private static final int CLEANUP_THRESHOLD = 10_000;

	private final int maxAttempts;
	private final Duration window;
	private final Clock clock;
	private final Map<String, Window> windows = new ConcurrentHashMap<>();

	public AttemptLimiter(int maxAttempts, Duration window, Clock clock) {
		this.maxAttempts = maxAttempts;
		this.window = window;
		this.clock = clock;
	}

	/**
	 * Counts one attempt for the key. Returns empty when the attempt is allowed, or the time until
	 * the window ends when the key is over its limit.
	 */
	public Optional<Duration> tryAcquire(String key) {
		Instant now = clock.instant();
		if (windows.size() > CLEANUP_THRESHOLD) {
			windows.values().removeIf(w -> !now.isBefore(w.end()));
		}
		Window current = windows.compute(key, (k, w) -> w == null || !now.isBefore(w.end())
				? new Window(now.plus(window), 1)
				: new Window(w.end(), w.count() + 1));
		if (current.count() <= maxAttempts) {
			return Optional.empty();
		}
		return Optional.of(Duration.between(now, current.end()));
	}

	private record Window(Instant end, int count) {
	}
}
