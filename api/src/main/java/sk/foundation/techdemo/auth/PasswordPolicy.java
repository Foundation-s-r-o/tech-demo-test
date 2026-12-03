package sk.foundation.techdemo.auth;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * The written password policy (SECURITY.md, "Password policy"). It returns violation codes, not
 * messages, so that the UI can translate them.
 *
 * <ul>
 * <li>{@code too_short} / {@code too_long}: at least 12 characters and at most 72 bytes in UTF-8.
 * BCrypt rejects a longer input, so a character with diacritics counts as two bytes.</li>
 * <li>{@code too_few_classes}: at least three of lower case, upper case, digit, other.</li>
 * <li>{@code contains_username}: the username must not occur in the password.</li>
 * <li>{@code too_common}: the password is on the common-password block list.</li>
 * </ul>
 * The no-reuse rule needs the password history; {@link PasswordResetService} applies it.
 */
@Component
public class PasswordPolicy {

	static final int MIN_LENGTH = 12;
	static final int MAX_BYTES = 72;
	static final int MIN_CLASSES = 3;

	/** A short block list of passwords that pass the class rule but appear in every breach corpus. */
	private static final Set<String> COMMON = Set.of(
			"password1234", "password123!", "passw0rd1234", "qwerty123456", "qwertz123456",
			"welcome12345", "letmein12345", "administrator1", "changeme1234", "heslo1234567");

	public List<String> violations(String username, String password) {
		List<String> violations = new ArrayList<>();
		if (password == null || password.length() < MIN_LENGTH) {
			violations.add("too_short");
			return violations;
		}
		if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
			violations.add("too_long");
		}
		if (characterClasses(password) < MIN_CLASSES) {
			violations.add("too_few_classes");
		}
		String lower = password.toLowerCase(Locale.ROOT);
		if (username != null && !username.isBlank() && lower.contains(username.toLowerCase(Locale.ROOT))) {
			violations.add("contains_username");
		}
		if (COMMON.contains(lower)) {
			violations.add("too_common");
		}
		return violations;
	}

	private static int characterClasses(String password) {
		boolean lower = false;
		boolean upper = false;
		boolean digit = false;
		boolean other = false;
		for (int i = 0; i < password.length(); i++) {
			char c = password.charAt(i);
			if (Character.isLowerCase(c)) {
				lower = true;
			} else if (Character.isUpperCase(c)) {
				upper = true;
			} else if (Character.isDigit(c)) {
				digit = true;
			} else {
				other = true;
			}
		}
		return (lower ? 1 : 0) + (upper ? 1 : 0) + (digit ? 1 : 0) + (other ? 1 : 0);
	}
}
