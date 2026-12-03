package sk.foundation.techdemo.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import sk.foundation.techdemo.infrastructure.mail.MailService;
import sk.foundation.techdemo.infrastructure.mail.OutboundMail;

/**
 * Self-service password reset by email link.
 *
 * <ul>
 * <li>The raw token (256 random bits) exists only in the mail. The database keeps its SHA-256 hash.</li>
 * <li>A token is single use and expires after {@code app.password-reset.ttl} (default 30 minutes).
 * A new request invalidates the older unused tokens of the account.</li>
 * <li>{@link #request} never reveals whether an account exists; the caller always answers 202.</li>
 * <li>A successful reset expires every session of the account.</li>
 * </ul>
 */
@Service
public class PasswordResetService {

	static final int HISTORY_DEPTH = 5;
	private static final int TOKEN_BYTES = 32;

	private final UserRepository userRepository;
	private final PasswordResetTokenRepository tokenRepository;
	private final PasswordHistoryRepository historyRepository;
	private final PasswordEncoder passwordEncoder;
	private final PasswordPolicy passwordPolicy;
	private final MailService mailService;
	private final SessionRegistry sessionRegistry;
	private final AccountEventRecorder events;
	private final Clock clock;
	private final Duration ttl;
	private final String resetUrl;
	private final SecureRandom random = new SecureRandom();

	@SuppressWarnings("java:S107") // Spring constructor injection; each argument is one collaborator.
	public PasswordResetService(UserRepository userRepository, PasswordResetTokenRepository tokenRepository,
			PasswordHistoryRepository historyRepository, PasswordEncoder passwordEncoder,
			PasswordPolicy passwordPolicy, MailService mailService, SessionRegistry sessionRegistry,
			AccountEventRecorder events, Clock clock,
			@Value("${app.password-reset.ttl:PT30M}") Duration ttl,
			@Value("${app.password-reset.url}") String resetUrl) {
		this.userRepository = userRepository;
		this.tokenRepository = tokenRepository;
		this.historyRepository = historyRepository;
		this.passwordEncoder = passwordEncoder;
		this.passwordPolicy = passwordPolicy;
		this.mailService = mailService;
		this.sessionRegistry = sessionRegistry;
		this.events = events;
		this.clock = clock;
		this.ttl = ttl;
		this.resetUrl = resetUrl;
	}

	/** Issues a token and mails the link when the address belongs to an enabled account. */
	@Transactional
	public void request(String email, String sourceAddr) {
		Optional<User> account = userRepository.findByEmailIgnoreCase(email.trim()).filter(User::isEnabled);
		if (account.isEmpty()) {
			events.record(AccountEventRecorder.RESET_REQUESTED, "info", null, sourceAddr, "unknown address");
			return;
		}
		User user = account.get();
		OutboundMail mail;
		try {
			mail = new OutboundMail(user.getEmail(), "Obnovenie hesla", "");
		} catch (IllegalArgumentException e) {
			// A 500 here would reveal that the account exists. The caller answers 202 as for an
			// unknown address, and the event tells the operator to correct the stored address.
			events.record(AccountEventRecorder.RESET_REQUESTED, "warning", user.getUsername(), sourceAddr,
					"stored address is not valid");
			return;
		}
		LocalDateTime now = LocalDateTime.now(clock);
		for (PasswordResetToken older : tokenRepository.findByUserIdAndUsedAtIsNull(user.getId())) {
			older.setUsedAt(now);
		}
		String rawToken = newToken();
		PasswordResetToken token = new PasswordResetToken();
		token.setUserId(user.getId());
		token.setTokenHash(hash(rawToken));
		token.setCreatedAt(now);
		token.setExpiresAt(now.plus(ttl));
		tokenRepository.save(token);
		events.record(AccountEventRecorder.RESET_REQUESTED, "info", user.getUsername(), sourceAddr, "link sent");
		mailService.send(new OutboundMail(mail.to(), mail.subject(), mailText(rawToken)));
	}

	/**
	 * Sets a new password with a valid token.
	 *
	 * @throws InvalidResetTokenException when the token is unknown, used or expired
	 * @throws PasswordPolicyException when the new password breaks the policy or reuses a recent one
	 */
	@Transactional
	public void confirm(String rawToken, String newPassword, String sourceAddr) {
		LocalDateTime now = LocalDateTime.now(clock);
		PasswordResetToken token = tokenRepository.findByTokenHash(hash(rawToken == null ? "" : rawToken))
				.filter(t -> t.getUsedAt() == null && now.isBefore(t.getExpiresAt()))
				.orElseThrow(InvalidResetTokenException::new);
		User user = userRepository.findById(token.getUserId()).filter(User::isEnabled)
				.orElseThrow(InvalidResetTokenException::new);

		List<String> violations = passwordPolicy.violations(user.getUsername(), newPassword);
		if (violations.isEmpty() && reusesRecentPassword(user, newPassword)) {
			violations = List.of("reused");
		}
		if (!violations.isEmpty()) {
			throw new PasswordPolicyException(violations);
		}
		if (tokenRepository.markUsed(token.getTokenId(), now) != 1) {
			throw new InvalidResetTokenException();
		}

		PasswordHistory previous = new PasswordHistory();
		previous.setUserId(user.getId());
		previous.setPasswordHash(user.getPassword());
		previous.setChangedAt(now);
		historyRepository.save(previous);

		user.setPassword(passwordEncoder.encode(newPassword));
		user.setPasswordChangedAt(now);
		userRepository.save(user);
		expireSessions(user.getUsername());
		events.record(AccountEventRecorder.RESET, "info", user.getUsername(), sourceAddr, "password changed");
	}

	private boolean reusesRecentPassword(User user, String newPassword) {
		if (passwordEncoder.matches(newPassword, user.getPassword())) {
			return true;
		}
		return historyRepository.findTop5ByUserIdOrderByChangedAtDesc(user.getId()).stream()
				.limit(HISTORY_DEPTH - 1L)
				.anyMatch(h -> passwordEncoder.matches(newPassword, h.getPasswordHash()));
	}

	private void expireSessions(String username) {
		sessionRegistry.getAllPrincipals().stream()
				.filter(p -> p instanceof AppUserDetails details && details.getUsername().equals(username))
				.flatMap(p -> sessionRegistry.getAllSessions(p, false).stream())
				.forEach(session -> session.expireNow());
	}

	private String mailText(String rawToken) {
		return String.join("\n",
				"Dobrý deň,",
				"",
				"dostali sme žiadosť o obnovenie hesla k vášmu účtu. Nové heslo si nastavíte na tejto adrese:",
				"",
				resetUrl + "#token=" + rawToken,
				"",
				"Odkaz platí " + ttl.toMinutes() + " minút a dá sa použiť iba raz.",
				"Ak ste o obnovenie hesla nežiadali, správu ignorujte. Vaše heslo zostáva bez zmeny.");
	}

	private String newToken() {
		byte[] bytes = new byte[TOKEN_BYTES];
		random.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	static String hash(String rawToken) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			return HexFormat.of().formatHex(digest.digest(rawToken.getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 not available", e);
		}
	}

	/** The token is unknown, already used, or expired. The message is the same for every case. */
	public static class InvalidResetTokenException extends RuntimeException {
		private static final long serialVersionUID = 1L;

		InvalidResetTokenException() {
			super("The reset link is invalid or has expired");
		}
	}

	/** The new password breaks the policy; {@link #getViolations()} holds the violation codes. */
	public static class PasswordPolicyException extends RuntimeException {
		private static final long serialVersionUID = 1L;
		private final transient List<String> violations;

		PasswordPolicyException(List<String> violations) {
			super("The new password does not meet the password policy");
			this.violations = List.copyOf(violations);
		}

		public List<String> getViolations() {
			return violations;
		}
	}
}
