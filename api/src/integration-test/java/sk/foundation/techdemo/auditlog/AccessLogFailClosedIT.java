package sk.foundation.techdemo.auditlog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.servlet.ServletException;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithUserDetails;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import sk.foundation.techdemo.BaseIT;
import sk.foundation.techdemo.registry.Person;
import sk.foundation.techdemo.registry.PersonDetail;
import sk.foundation.techdemo.registry.PersonDetailRepository;
import sk.foundation.techdemo.registry.PersonUidService;
import sk.foundation.techdemo.registry.RegistryPersonRepository;

/**
 * Fail-closed read: when the access-log entry cannot be written, the personal-data read fails and
 * returns no personal data.
 */
@TestPropertySource(properties =
		"spring.datasource.url=jdbc:h2:mem:accesslogfailclosedit;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE")
class AccessLogFailClosedIT extends BaseIT {

	private static final String FAMILY_NAME = "Failclosedova";

	@MockitoBean
	private AccessLogService accessLogService;
	@Autowired
	private RegistryPersonRepository personRepository;
	@Autowired
	private PersonDetailRepository detailRepository;
	@Autowired
	private PersonUidService personUidService;

	@Test
	@WithUserDetails("dpo")
	void readFailsWithoutDataWhenTheAccessLogCannotBeWritten() throws Exception {
		// given
		String uid = persistPerson();
		doThrow(new IllegalStateException("access log unavailable")).when(accessLogService)
				.record(any(), any(), any(), any(), any(), any());

		// when: the request fails inside the servlet; the container turns this into a 500 without a body
		ServletException failure = assertThrows(ServletException.class,
				() -> mockMvc.perform(get("/api/persons/{uid}", uid).header("X-Access-Purpose", "oversight")
						.accept(MediaType.APPLICATION_JSON)));

		// then: the cause is the access-log failure, so no response with personal data was written
		assertInstanceOf(IllegalStateException.class, failure.getRootCause());
		assertEquals("access log unavailable", failure.getRootCause().getMessage());
	}

	private String persistPerson() {
		Person person = new Person();
		person.setPersonUid(personUidService.generate());
		person.setAnonymized(false);
		person.setCreatedAt(LocalDateTime.now());
		person.setCreatedBy("admin");
		personRepository.save(person);
		PersonDetail detail = new PersonDetail();
		detail.setPersonUid(person.getPersonUid());
		detail.setGivenNames("Eva");
		detail.setFamilyName(FAMILY_NAME);
		detail.setSex("F");
		detail.setDateOfBirth(LocalDate.parse("1990-01-01"));
		detail.setDateOfBirthPrecision("day");
		detail.setCitizenship("703");
		detail.setValidFrom(LocalDate.parse("2000-01-01"));
		detail.setRecordedAt(LocalDateTime.now());
		detail.setRecordedBy("admin");
		detailRepository.save(detail);
		return person.getPersonUid();
	}
}
