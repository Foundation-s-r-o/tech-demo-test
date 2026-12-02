package sk.foundation.techdemo.infrastructure.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class TraceContextFilterTest {

	private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
	private final TraceContextFilter filter = new TraceContextFilter();

	@Test
	void continuesAValidIncomingTrace() throws Exception {
		// given
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.addHeader("traceparent", "00-" + TRACE_ID + "-00f067aa0ba902b7-01");
		request.setRemoteAddr("10.0.0.5");
		MockHttpServletResponse response = new MockHttpServletResponse();
		Map<String, String> seen = new HashMap<>();

		// when
		filter.doFilter(request, response, new MockFilterChain() {
			@Override
			public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
				seen.putAll(MDC.getCopyOfContextMap());
			}
		});

		// then: same trace, new span, MDC filled during the request and cleared after it
		assertEquals(TRACE_ID, seen.get("traceId"));
		assertEquals("10.0.0.5", seen.get("clientAddr"));
		assertNotEquals("00f067aa0ba902b7", seen.get("spanId"));
		assertTrue(response.getHeader("traceparent").startsWith("00-" + TRACE_ID + "-"));
		assertNull(MDC.get("traceId"));
	}

	@Test
	void startsANewTraceForAMissingOrInvalidHeader() {
		assertTrue(TraceContextFilter.incomingTraceId(null).matches("[0-9a-f]{32}"));
		assertNotEquals(TRACE_ID, TraceContextFilter.incomingTraceId("01-" + TRACE_ID + "-00f067aa0ba902b7-01"));
		assertNotEquals("0".repeat(32),
				TraceContextFilter.incomingTraceId("00-" + "0".repeat(32) + "-00f067aa0ba902b7-01"));
		assertEquals(TRACE_ID, TraceContextFilter.incomingTraceId("00-" + TRACE_ID + "-00f067aa0ba902b7-01"));
	}
}
