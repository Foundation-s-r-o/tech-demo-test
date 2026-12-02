package sk.foundation.techdemo.infrastructure.mail;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.retry.RetryException;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * Sends transactional mail asynchronously over SMTP, with retry and exponential backoff.
 *
 * <p>Mail is optional: without {@code spring.mail.host} no {@link JavaMailSender} exists, and every
 * message is dropped with the outcome {@code disabled}. The counter {@code mail.messages} (tag
 * {@code outcome}: sent, failed, disabled) is the availability signal. Mail is not part of
 * {@code /actuator/health}, so a mail outage does not mark the application down.
 *
 * <p>Logs never contain the recipient or the message text, because both can be personal data.
 */
@Slf4j
@Service
public class MailService implements DisposableBean {

	static final String METRIC = "mail.messages";

	private final ObjectProvider<JavaMailSender> mailSender;
	private final Executor executor;
	private final MeterRegistry meterRegistry;
	private final RetryTemplate retryTemplate;
	private final String from;

	@Autowired
	public MailService(
			ObjectProvider<JavaMailSender> mailSender,
			MeterRegistry meterRegistry,
			@Value("${app.mail.from}") String from,
			@Value("${app.mail.max-retries:3}") long maxRetries,
			@Value("${app.mail.initial-delay:PT2S}") Duration initialDelay) {
		this(mailSender, newPool(), meterRegistry, from, maxRetries, initialDelay);
	}

	/** Test seam: the caller supplies the executor. */
	MailService(ObjectProvider<JavaMailSender> mailSender, Executor executor, MeterRegistry meterRegistry,
			String from, long maxRetries, Duration initialDelay) {
		this.mailSender = mailSender;
		this.executor = executor;
		this.meterRegistry = meterRegistry;
		this.from = from;
		this.retryTemplate = new RetryTemplate(RetryPolicy.builder()
				.maxRetries(maxRetries)
				.delay(initialDelay)
				.multiplier(2)
				.includes(MailException.class)
				.build());
	}

	/**
	 * A small private pool, so that slow SMTP retries never block request threads. It is not a bean:
	 * an {@link Executor} bean would replace Spring Boot's default application task executor.
	 */
	private static ThreadPoolTaskExecutor newPool() {
		ThreadPoolTaskExecutor pool = new ThreadPoolTaskExecutor();
		pool.setThreadNamePrefix("mail-");
		pool.setCorePoolSize(2);
		pool.setMaxPoolSize(2);
		pool.setQueueCapacity(500);
		pool.setWaitForTasksToCompleteOnShutdown(true);
		pool.setAwaitTerminationSeconds(30);
		pool.initialize();
		return pool;
	}

	@Override
	public void destroy() {
		if (executor instanceof ThreadPoolTaskExecutor pool) {
			pool.shutdown();
		}
	}

	/**
	 * Queues the message and returns at once. The future completes with true when the SMTP server
	 * accepted the message, and with false when mail is disabled or all attempts failed.
	 */
	public CompletableFuture<Boolean> send(OutboundMail mail) {
		JavaMailSender sender = mailSender.getIfAvailable();
		if (sender == null) {
			log.info("Outbound mail is disabled (no spring.mail.host); one message dropped");
			count("disabled");
			return CompletableFuture.completedFuture(false);
		}
		SimpleMailMessage message = new SimpleMailMessage();
		message.setFrom(from);
		message.setTo(mail.to());
		message.setSubject(mail.subject());
		message.setText(mail.text());
		return CompletableFuture.supplyAsync(() -> deliver(sender, message), executor);
	}

	private boolean deliver(JavaMailSender sender, SimpleMailMessage message) {
		try {
			retryTemplate.execute(() -> {
				sender.send(message);
				return null;
			});
			count("sent");
			return true;
		} catch (RetryException e) {
			log.error("Outbound mail failed after all retries: {}", e.getCause() == null
					? e.getMessage() : e.getCause().getClass().getSimpleName());
			count("failed");
			return false;
		}
	}

	private void count(String outcome) {
		meterRegistry.counter(METRIC, "outcome", outcome).increment();
	}
}
