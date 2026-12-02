package sk.foundation.techdemo.infrastructure.mail;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetupTest;

import jakarta.mail.internet.MimeMessage;

import sk.foundation.techdemo.BaseIT;

/**
 * Sends a real SMTP message to an in-process GreenMail server (no Docker). GreenMail starts in a
 * static field, so that its port is known before the Spring context reads the mail properties.
 */
class MailServiceIT extends BaseIT {

	private static final GreenMail SMTP = startSmtp();

	@Autowired
	private MailService mailService;

	@DynamicPropertySource
	static void mailProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.mail.host", () -> "localhost");
		registry.add("spring.mail.port", () -> SMTP.getSmtp().getPort());
		// GreenMail runs plain SMTP without authentication; production keeps STARTTLS and AUTH.
		registry.add("spring.mail.properties.mail.smtp.auth", () -> "false");
		registry.add("spring.mail.properties.mail.smtp.starttls.enable", () -> "false");
		registry.add("spring.mail.properties.mail.smtp.starttls.required", () -> "false");
	}

	@AfterAll
	static void stopSmtp() {
		SMTP.stop();
	}

	@Test
	void deliversAMessageOverSmtp() throws Exception {
		// given
		OutboundMail mail = new OutboundMail("citizen@example.org", "Account activation", "Your link");

		// when
		boolean sent = mailService.send(mail).get();

		// then
		assertTrue(sent);
		assertTrue(SMTP.waitForIncomingEmail(5000, 1));
		MimeMessage received = SMTP.getReceivedMessages()[0];
		assertEquals("Account activation", received.getSubject());
		assertEquals("citizen@example.org", received.getAllRecipients()[0].toString());
		assertEquals("no-reply@localhost", received.getFrom()[0].toString());
	}

	private static GreenMail startSmtp() {
		GreenMail greenMail = new GreenMail(ServerSetupTest.SMTP.dynamicPort());
		greenMail.start();
		return greenMail;
	}
}
