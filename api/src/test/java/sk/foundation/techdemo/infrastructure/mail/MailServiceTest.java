package sk.foundation.techdemo.infrastructure.mail;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class MailServiceTest {

	private static final OutboundMail MAIL = new OutboundMail("citizen@example.org", "Activation", "Body");

	private final JavaMailSender sender = mock(JavaMailSender.class);
	private final MeterRegistry registry = new SimpleMeterRegistry();

	@Test
	void sendsAndCountsTheMessage() {
		// given
		MailService service = service(provider(sender));

		// when
		boolean sent = service.send(MAIL).join();

		// then
		assertTrue(sent);
		verify(sender).send(any(SimpleMailMessage.class));
		assertEquals(1.0, count("sent"));
	}

	@Test
	void retriesATransientFailure() {
		// given
		doThrow(new MailSendException("down")).doThrow(new MailSendException("down")).doNothing()
				.when(sender).send(any(SimpleMailMessage.class));
		MailService service = service(provider(sender));

		// when
		boolean sent = service.send(MAIL).join();

		// then
		assertTrue(sent);
		verify(sender, times(3)).send(any(SimpleMailMessage.class));
	}

	@Test
	void reportsFailureAfterAllRetries() {
		// given
		doThrow(new MailSendException("down")).when(sender).send(any(SimpleMailMessage.class));
		MailService service = service(provider(sender));

		// when
		boolean sent = service.send(MAIL).join();

		// then: one attempt plus three retries
		assertFalse(sent);
		verify(sender, times(4)).send(any(SimpleMailMessage.class));
		assertEquals(1.0, count("failed"));
	}

	@Test
	void dropsTheMessageWhenMailIsDisabled() {
		// given
		MailService service = service(provider(null));

		// when
		boolean sent = service.send(MAIL).join();

		// then
		assertFalse(sent);
		assertEquals(1.0, count("disabled"));
	}

	@Test
	void rejectsHeaderInjection() {
		assertThrows(IllegalArgumentException.class,
				() -> new OutboundMail("citizen@example.org", "Hi\r\nBcc: other@example.org", "Body"));
		assertThrows(IllegalArgumentException.class,
				() -> new OutboundMail("a@example.org, b@example.org", "Hi", "Body"));
		assertThrows(IllegalArgumentException.class, () -> new OutboundMail("not an address", "Hi", "Body"));
		verify(sender, never()).send(any(SimpleMailMessage.class));
	}

	private MailService service(ObjectProvider<JavaMailSender> provider) {
		return new MailService(provider, Runnable::run, registry, "no-reply@example.org", 3, Duration.ofMillis(1));
	}

	@SuppressWarnings("unchecked")
	private static ObjectProvider<JavaMailSender> provider(JavaMailSender value) {
		ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
		when(provider.getIfAvailable()).thenReturn(value);
		return provider;
	}

	private double count(String outcome) {
		return registry.counter(MailService.METRIC, "outcome", outcome).count();
	}
}
