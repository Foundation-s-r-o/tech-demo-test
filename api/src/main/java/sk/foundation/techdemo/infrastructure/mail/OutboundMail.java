package sk.foundation.techdemo.infrastructure.mail;

import java.util.Objects;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;

/**
 * One plain-text transactional message. The constructor rejects values that could inject mail
 * headers: a line break in the subject, or a recipient that is not one strict RFC 822 address.
 */
public record OutboundMail(String to, String subject, String text) {

	public OutboundMail {
		Objects.requireNonNull(to, "to");
		Objects.requireNonNull(subject, "subject");
		Objects.requireNonNull(text, "text");
		if (subject.indexOf('\r') >= 0 || subject.indexOf('\n') >= 0) {
			throw new IllegalArgumentException("The mail subject must be one line");
		}
		try {
			InternetAddress[] parsed = InternetAddress.parse(to, true);
			if (parsed.length != 1) {
				throw new IllegalArgumentException("The mail must have exactly one recipient");
			}
			parsed[0].validate();
		} catch (AddressException e) {
			throw new IllegalArgumentException("The mail recipient is not a valid address", e);
		}
	}
}
