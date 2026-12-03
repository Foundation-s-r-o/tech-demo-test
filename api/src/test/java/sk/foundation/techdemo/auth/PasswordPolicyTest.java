package sk.foundation.techdemo.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class PasswordPolicyTest {

	private final PasswordPolicy policy = new PasswordPolicy();

	@Test
	void acceptsALongMixedPassword() {
		assertTrue(policy.violations("jana", "Modry-Kon-2026").isEmpty());
	}

	@Test
	void rejectsAShortPassword() {
		assertEquals(List.of("too_short"), policy.violations("jana", "Ab1!"));
	}

	@Test
	void rejectsAnOverlongPassword() {
		assertEquals(List.of("too_long"), policy.violations("jana", "Ab1!".repeat(40)));
	}

	@Test
	void acceptsSeventyTwoBytes() {
		assertTrue(policy.violations("jana", "Ab1!".repeat(18)).isEmpty());
	}

	@Test
	void countsBytesNotCharacters() {
		// 38 characters, 73 bytes: each "č" is two bytes in UTF-8.
		String password = "Ab1" + "č".repeat(35);
		assertEquals(38, password.length());
		assertEquals(List.of("too_long"), policy.violations("jana", password));
	}

	@Test
	void rejectsTooFewCharacterClasses() {
		assertEquals(List.of("too_few_classes"), policy.violations("jana", "onlylowercaseletters"));
	}

	@Test
	void rejectsThePasswordWithTheUsername() {
		assertEquals(List.of("contains_username"), policy.violations("Jana", "xxJANAxx-2026"));
	}

	@Test
	void rejectsACommonPassword() {
		assertEquals(List.of("too_common"), policy.violations("jana", "Password123!"));
	}
}
