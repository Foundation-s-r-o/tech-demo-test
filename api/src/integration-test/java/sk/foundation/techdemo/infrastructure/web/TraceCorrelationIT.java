package sk.foundation.techdemo.infrastructure.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import sk.foundation.techdemo.BaseIT;
import sk.foundation.techdemo.auditlog.AuditLogRepository;
import sk.foundation.techdemo.registry.Person;
import sk.foundation.techdemo.registry.PersonUidService;
import sk.foundation.techdemo.registry.RegistryPersonRepository;

/** The trace ID of a request reaches the response header and the audit entry of the change. */
@TestPropertySource(properties =
		"spring.datasource.url=jdbc:h2:mem:tracecorrelationit;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE")
class TraceCorrelationIT extends BaseIT {

	private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

	@Autowired
	private WebApplicationContext webContext;
	@Autowired
	private TraceContextFilter traceContextFilter;
	@Autowired
	private AuditLogRepository auditLogRepository;
	@Autowired
	private RegistryPersonRepository personRepository;
	@Autowired
	private PersonUidService personUidService;

	private MockMvc tracedMvc;

	@BeforeEach
	void setUpTracedMvc() {
		// The base MockMvc has no servlet filters; this one adds the trace filter before security.
		tracedMvc = MockMvcBuilders.webAppContextSetup(webContext)
				.addFilters(traceContextFilter)
				.apply(springSecurity())
				.build();
	}

	@Test
	@WithUserDetails("dpo")
	void theTraceIdBecomesTheAuditRequestId() throws Exception {
		// given
		String uid = persistPerson();

		// when
		tracedMvc.perform(post("/api/gdpr/requests").with(csrf())
				.header("traceparent", "00-" + TRACE_ID + "-00f067aa0ba902b7-01")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"personUid\":\"" + uid + "\",\"requesterRef\":\"REQ-T\",\"requestType\":\"access\"}"))
				.andExpect(status().isCreated())
				.andExpect(header().string("traceparent",
						org.hamcrest.Matchers.startsWith("00-" + TRACE_ID + "-")));

		// then
		assertTrue(auditLogRepository.findAllByOrderByAuditIdAsc().stream()
				.anyMatch(e -> TRACE_ID.equals(e.getRequestId())));
	}

	@Test
	void anUnauthenticatedRequestAlsoGetsATraceId() throws Exception {
		String traceparent = tracedMvc.perform(get("/api/persons"))
				.andExpect(status().isUnauthorized())
				.andReturn().getResponse().getHeader("traceparent");
		assertEquals(55, traceparent.length());
	}

	private String persistPerson() {
		Person person = new Person();
		person.setPersonUid(personUidService.generate());
		person.setAnonymized(false);
		person.setCreatedAt(LocalDateTime.now());
		person.setCreatedBy("admin");
		personRepository.save(person);
		return person.getPersonUid();
	}
}
