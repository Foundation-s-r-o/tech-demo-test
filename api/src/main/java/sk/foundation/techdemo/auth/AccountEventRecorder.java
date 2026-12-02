package sk.foundation.techdemo.auth;

import java.time.LocalDateTime;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;

import sk.foundation.techdemo.auditlog.SecurityEvent;
import sk.foundation.techdemo.auditlog.SecurityEventRepository;

/**
 * Writes account events (password reset, rate limiting) to AUDIT.SECURITY_EVENT. The actor is a
 * username or null, never an email address or a token. Each event commits in its own transaction,
 * so that a rejected request still leaves its event.
 */
@Component
@RequiredArgsConstructor
public class AccountEventRecorder {

	static final String RESET_REQUESTED = "password_reset_requested";
	static final String RESET = "password_reset";
	static final String RATE_LIMITED = "rate_limited";

	private final SecurityEventRepository securityEventRepository;

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public void record(String type, String severity, String actor, String sourceAddr, String details) {
		SecurityEvent event = new SecurityEvent();
		event.setEventTime(LocalDateTime.now());
		event.setEventType(type);
		event.setSeverity(severity);
		event.setActor(actor);
		event.setSourceAddr(sourceAddr);
		event.setDetails(details);
		securityEventRepository.save(event);
	}
}
