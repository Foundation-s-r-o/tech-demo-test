package sk.foundation.techdemo.auth;

import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Public self-service password reset. Both endpoints need the CSRF token like every other POST.
 *
 * <p>Limits (per application instance): a source address may request 5 links and try 10
 * confirmations per 15 minutes, otherwise 429 with {@code Retry-After}. An account receives at most
 * 3 links per hour; further requests still answer 202, so the limit reveals nothing about the account.
 */
@RestController
@RequestMapping(path = "/api/auth/password-reset")
public class PasswordResetController {

	private static final Duration SOURCE_WINDOW = Duration.ofMinutes(15);

	private final PasswordResetService passwordResetService;
	private final AccountEventRecorder events;
	private final AttemptLimiter requestsPerSource;
	private final AttemptLimiter confirmationsPerSource;
	private final AttemptLimiter linksPerAccount;

	public PasswordResetController(PasswordResetService passwordResetService, AccountEventRecorder events,
			Clock clock) {
		this.passwordResetService = passwordResetService;
		this.events = events;
		this.requestsPerSource = new AttemptLimiter(5, SOURCE_WINDOW, clock);
		this.confirmationsPerSource = new AttemptLimiter(10, SOURCE_WINDOW, clock);
		this.linksPerAccount = new AttemptLimiter(3, Duration.ofHours(1), clock);
	}

	public record ResetRequestDTO(@NotBlank @Email @Size(max = 320) String email) {
	}

	public record ResetConfirmDTO(@NotBlank @Size(max = 128) String token,
			@NotBlank @Size(max = PasswordPolicy.MAX_BYTES) String newPassword) {
	}

	/** Always 202 for a well-formed request: the answer never tells whether the address has an account. */
	@PostMapping("/request")
	public ResponseEntity<Void> request(@Valid @RequestBody ResetRequestDTO dto, HttpServletRequest http) {
		String source = http.getRemoteAddr();
		Optional<ResponseEntity<Void>> limited = limit(requestsPerSource, source, "reset request");
		if (limited.isPresent()) {
			return limited.get();
		}
		String accountKey = dto.email().trim().toLowerCase(Locale.ROOT);
		if (linksPerAccount.tryAcquire(PasswordResetService.hash(accountKey)).isPresent()) {
			events.record(AccountEventRecorder.RATE_LIMITED, "warning", null, source, "reset links per account");
			return ResponseEntity.accepted().build();
		}
		passwordResetService.request(dto.email(), source);
		return ResponseEntity.accepted().build();
	}

	@PostMapping("/confirm")
	public ResponseEntity<Void> confirm(@Valid @RequestBody ResetConfirmDTO dto, HttpServletRequest http) {
		String source = http.getRemoteAddr();
		Optional<ResponseEntity<Void>> limited = limit(confirmationsPerSource, source, "reset confirmation");
		if (limited.isPresent()) {
			return limited.get();
		}
		passwordResetService.confirm(dto.token(), dto.newPassword(), source);
		return ResponseEntity.noContent().build();
	}

	@ExceptionHandler(PasswordResetService.InvalidResetTokenException.class)
	public ProblemDetail invalidToken(PasswordResetService.InvalidResetTokenException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
		problem.setTitle("Invalid reset link");
		problem.setProperty("code", "invalid_token");
		return problem;
	}

	@ExceptionHandler(PasswordResetService.PasswordPolicyException.class)
	public ProblemDetail weakPassword(PasswordResetService.PasswordPolicyException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
		problem.setTitle("Password policy");
		problem.setProperty("code", "password_policy");
		problem.setProperty("violations", ex.getViolations());
		return problem;
	}

	private Optional<ResponseEntity<Void>> limit(AttemptLimiter limiter, String source, String what) {
		Optional<Duration> retryAfter = limiter.tryAcquire(source);
		if (retryAfter.isEmpty()) {
			return Optional.empty();
		}
		events.record(AccountEventRecorder.RATE_LIMITED, "warning", null, source, what + " per source");
		long seconds = Math.max(1, retryAfter.get().toSeconds());
		return Optional.of(ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
				.header(HttpHeaders.RETRY_AFTER, Long.toString(seconds))
				.build());
	}
}
