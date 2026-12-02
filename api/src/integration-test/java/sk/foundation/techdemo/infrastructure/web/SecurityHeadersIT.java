package sk.foundation.techdemo.infrastructure.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;

import sk.foundation.techdemo.BaseIT;

/**
 * Security headers of the filter chain (TASKS.md task 50). The prod profile cannot start before the
 * PostgreSQL profile exists (task 38), so the test checks the same filter chain under the it profile;
 * the headers do not depend on the profile.
 */
class SecurityHeadersIT extends BaseIT {

	@Test
	void httpsResponsesCarryHstsAndTheHardeningHeaders() throws Exception {
		mockMvc.perform(get("/actuator/health").secure(true))
				.andExpect(status().isOk())
				.andExpect(header().string("Strict-Transport-Security", "max-age=31536000 ; includeSubDomains"))
				.andExpect(header().string("X-Content-Type-Options", "nosniff"))
				.andExpect(header().string("X-Frame-Options", "DENY"))
				.andExpect(header().string("Content-Security-Policy",
						Matchers.containsString("frame-ancestors 'none'")))
				.andExpect(header().string("Referrer-Policy", "same-origin"));
	}

	@Test
	void plainHttpResponsesCarryNoHsts() throws Exception {
		// Browsers ignore HSTS over plain HTTP; the edge redirects HTTP to HTTPS before the app.
		mockMvc.perform(get("/actuator/health"))
				.andExpect(status().isOk())
				.andExpect(header().doesNotExist("Strict-Transport-Security"));
	}
}
