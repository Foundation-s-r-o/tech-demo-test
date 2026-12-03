package sk.foundation.techdemo.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import sk.foundation.techdemo.BaseIT;
import sk.foundation.techdemo.auditlog.SecurityEventRepository;
import sk.foundation.techdemo.infrastructure.mail.MailService;
import sk.foundation.techdemo.infrastructure.mail.OutboundMail;

/**
 * Password reset over HTTP with real transactions (no enclosing test transaction). The mail is
 * captured from a mocked {@link MailService}, which is the only place where the raw token exists.
 */
@TestPropertySource(properties =
		"spring.datasource.url=jdbc:h2:mem:passwordresetit;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE")
class PasswordResetIT extends BaseIT {

	private static final String OLD_PASSWORD = "Stare-Heslo-2025";
	private static final String NEW_PASSWORD = "Nove-Heslo-2026!";
	private static final Pattern TOKEN = Pattern.compile("#token=([A-Za-z0-9_-]+)");

	@MockitoBean
	private MailService mailService;
	@Autowired
	private UserRepository userRepository;
	@Autowired
	private PasswordResetTokenRepository tokenRepository;
	@Autowired
	private SecurityEventRepository securityEventRepository;
	@Autowired
	private PasswordEncoder passwordEncoder;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@Autowired
	private PasswordResetService passwordResetService;

	private String username;
	private String email;

	@BeforeEach
	void createAccount() {
		username = "reset-" + UUID.randomUUID().toString().substring(0, 8);
		email = username + "@example.org";
		User user = new User();
		user.setUsername(username);
		user.setPassword(passwordEncoder.encode(OLD_PASSWORD));
		user.setFirstName("Reset");
		user.setLastName("Test");
		user.setRole(Role.AGENCY_READER.name());
		user.setEnabled(true);
		user.setEmail(email);
		userRepository.save(user);
		when(mailService.send(any())).thenReturn(CompletableFuture.completedFuture(true));
	}

	@Test
	void resetsThePasswordAndConsumesTheToken() throws Exception {
		// given
		String token = requestToken(email, "10.1.0.1");

		// when
		mockMvc.perform(confirm(token, NEW_PASSWORD, "10.1.0.1")).andExpect(status().isNoContent());

		// then: the new password logs in, the old one does not, and the token is spent
		login(username, NEW_PASSWORD).andExpect(status().isOk());
		login(username, OLD_PASSWORD).andExpect(status().isUnauthorized());
		mockMvc.perform(confirm(token, "Dalsie-Heslo-2027!", "10.1.0.1"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("invalid_token"));
		assertTrue(securityEventRepository.findAll().stream()
				.anyMatch(e -> "password_reset".equals(e.getEventType()) && username.equals(e.getActor())));
	}

	@Test
	void unknownAddressGetsTheSameAnswerAndNoMail() throws Exception {
		// when
		mockMvc.perform(request("nobody-" + UUID.randomUUID() + "@example.org", "10.1.0.2"))
				.andExpect(status().isAccepted());

		// then
		verify(mailService, never()).send(any());
	}

	@Test
	void storesOnlyTheTokenHash() throws Exception {
		// given / when
		String token = requestToken(email, "10.1.0.3");

		// then
		assertTrue(tokenRepository.findAll().stream().noneMatch(t -> token.equals(t.getTokenHash())));
		String hash = PasswordResetService.hash(token);
		assertTrue(tokenRepository.findAll().stream().anyMatch(t -> hash.equals(t.getTokenHash())));
	}

	@Test
	void rejectsAnExpiredToken() throws Exception {
		// given: a token that expired one minute ago
		String raw = "expired-" + UUID.randomUUID();
		PasswordResetToken token = new PasswordResetToken();
		token.setUserId(userRepository.findByUsername(username).orElseThrow().getId());
		token.setTokenHash(PasswordResetService.hash(raw));
		token.setCreatedAt(LocalDateTime.now().minusMinutes(31));
		token.setExpiresAt(LocalDateTime.now().minusMinutes(1));
		tokenRepository.save(token);

		// when / then
		mockMvc.perform(confirm(raw, NEW_PASSWORD, "10.1.0.4"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("invalid_token"));
	}

	@Test
	void rejectsAWeakOrReusedPasswordAndKeepsTheToken() throws Exception {
		// given
		String token = requestToken(email, "10.1.0.5");

		// when / then
		mockMvc.perform(confirm(token, "short", "10.1.0.5"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.violations[0]").value("too_short"));
		mockMvc.perform(confirm(token, OLD_PASSWORD, "10.1.0.5"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.violations[0]").value("reused"));
		mockMvc.perform(confirm(token, NEW_PASSWORD, "10.1.0.5")).andExpect(status().isNoContent());
	}

	@Test
	void rejectsAPasswordOverSeventyTwoBytesAndKeepsTheToken() throws Exception {
		// given: 38 characters, 73 bytes in UTF-8. BCrypt rejects more than 72 bytes.
		String token = requestToken(email, "10.1.0.8");
		String tooLong = "Ab1" + "\u010d".repeat(35);

		// when / then
		mockMvc.perform(confirm(token, tooLong, "10.1.0.8"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.violations[0]").value("too_long"));
		mockMvc.perform(confirm(token, NEW_PASSWORD, "10.1.0.8")).andExpect(status().isNoContent());
	}

	@Test
	void aTokenIsMarkedUsedOnlyOnce() throws Exception {
		// given
		String raw = requestToken(email, "10.1.0.9");
		Long tokenId = tokenRepository.findAll().stream()
				.filter(t -> PasswordResetService.hash(raw).equals(t.getTokenHash()))
				.findFirst().orElseThrow().getTokenId();
		TransactionTemplate tx = new TransactionTemplate(transactionManager);

		// when: two confirmations race for the same token
		Integer first = tx.execute(status -> tokenRepository.markUsed(tokenId, LocalDateTime.now()));
		Integer second = tx.execute(status -> tokenRepository.markUsed(tokenId, LocalDateTime.now()));

		// then: only the first one wins, and the HTTP confirmation fails
		assertEquals(1, first);
		assertEquals(0, second);
		mockMvc.perform(confirm(raw, NEW_PASSWORD, "10.1.0.9"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("invalid_token"));
	}

	@Test
	void anInvalidStoredAddressEndsTheRequestWithoutMail() {
		// given: a stored address that the mail layer rejects (two recipients)
		String stored = username + "@example.org, other@example.org";
		User user = userRepository.findByUsername(username).orElseThrow();
		user.setEmail(stored);
		userRepository.save(user);
		clearInvocations(mailService);

		// when: the service call returns normally, so the controller answers 202 as for an unknown address
		passwordResetService.request(stored, "10.1.0.10");

		// then
		verify(mailService, never()).send(any());
		assertTrue(securityEventRepository.findAll().stream()
				.anyMatch(e -> username.equals(e.getActor()) && "warning".equals(e.getSeverity())));
	}

	@Test
	void aResetExpiresTheOpenSessions() throws Exception {
		// given: a logged-in session
		MockHttpSession session = (MockHttpSession) login(username, OLD_PASSWORD)
				.andExpect(status().isOk()).andReturn().getRequest().getSession(false);
		mockMvc.perform(get("/api/auth/currentuser").session(session)).andExpect(status().isOk());
		String token = requestToken(email, "10.1.0.6");

		// when
		mockMvc.perform(confirm(token, NEW_PASSWORD, "10.1.0.6")).andExpect(status().isNoContent());

		// then
		mockMvc.perform(get("/api/auth/currentuser").session(session)).andExpect(status().isUnauthorized());
	}

	@Test
	void limitsRequestsPerSource() throws Exception {
		for (int i = 0; i < 5; i++) {
			mockMvc.perform(request("limit-" + i + "@example.org", "10.1.0.7")).andExpect(status().isAccepted());
		}
		mockMvc.perform(request("limit-5@example.org", "10.1.0.7"))
				.andExpect(status().isTooManyRequests())
				.andExpect(header().exists("Retry-After"));
	}

	@Test
	void limitsLinksPerAccountWithoutRevealingIt() throws Exception {
		for (int i = 0; i < 3; i++) {
			requestToken(email, "10.1.1." + i);
		}
		clearInvocations(mailService);

		mockMvc.perform(request(email, "10.1.1.9")).andExpect(status().isAccepted());
		verify(mailService, never()).send(any());
	}

	private String requestToken(String address, String source) throws Exception {
		clearInvocations(mailService);
		mockMvc.perform(request(address, source)).andExpect(status().isAccepted());
		ArgumentCaptor<OutboundMail> mail = ArgumentCaptor.forClass(OutboundMail.class);
		verify(mailService).send(mail.capture());
		assertEquals(address, mail.getValue().to());
		Matcher matcher = TOKEN.matcher(mail.getValue().text());
		assertTrue(matcher.find(), "the mail contains the reset link");
		return matcher.group(1);
	}

	private MockHttpServletRequestBuilder request(String address, String source) {
		return post("/api/auth/password-reset/request").with(csrf()).with(from(source))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"" + address + "\"}");
	}

	private MockHttpServletRequestBuilder confirm(String token, String password, String source) {
		return post("/api/auth/password-reset/confirm").with(csrf()).with(from(source))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"token\":\"" + token + "\",\"newPassword\":\"" + password + "\"}");
	}

	private ResultActions login(String user, String password) throws Exception {
		return mockMvc.perform(post("/api/auth/login").with(csrf())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"username\":\"" + user + "\",\"password\":\"" + password + "\"}"));
	}

	private static RequestPostProcessor from(String address) {
		return request -> {
			request.setRemoteAddr(address);
			return request;
		};
	}
}
