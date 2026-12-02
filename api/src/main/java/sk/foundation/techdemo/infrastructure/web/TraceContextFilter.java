package sk.foundation.techdemo.infrastructure.web;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * W3C Trace Context for every request. The filter accepts a valid incoming {@code traceparent} or
 * creates a new trace, puts {@code traceId}, {@code spanId} and {@code clientAddr} into the logging
 * MDC, and returns {@code traceparent} on the response. It runs before Spring Security, so that a
 * 401 or 403 also carries the trace ID. Audit entries use the trace ID as request ID when the
 * caller sends no {@code X-Request-Id}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceContextFilter extends OncePerRequestFilter {

	public static final String HEADER = "traceparent";
	public static final String TRACE_ID = "traceId";
	public static final String SPAN_ID = "spanId";
	public static final String CLIENT_ADDR = "clientAddr";

	private static final Pattern TRACEPARENT =
			Pattern.compile("^00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})$");
	private static final String INVALID_TRACE_ID = "0".repeat(32);
	private static final SecureRandom RANDOM = new SecureRandom();

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String traceId = incomingTraceId(request.getHeader(HEADER));
		String spanId = randomHex(8);
		response.setHeader(HEADER, "00-" + traceId + "-" + spanId + "-01");
		MDC.put(TRACE_ID, traceId);
		MDC.put(SPAN_ID, spanId);
		MDC.put(CLIENT_ADDR, request.getRemoteAddr());
		try {
			chain.doFilter(request, response);
		} finally {
			MDC.remove(TRACE_ID);
			MDC.remove(SPAN_ID);
			MDC.remove(CLIENT_ADDR);
		}
	}

	/** Returns the trace ID of the current request, or null outside a request. */
	public static String currentTraceId() {
		return MDC.get(TRACE_ID);
	}

	static String incomingTraceId(String traceparent) {
		if (traceparent != null) {
			Matcher matcher = TRACEPARENT.matcher(traceparent.trim());
			if (matcher.matches() && !INVALID_TRACE_ID.equals(matcher.group(1))) {
				return matcher.group(1);
			}
		}
		return randomHex(16);
	}

	private static String randomHex(int bytes) {
		byte[] value = new byte[bytes];
		RANDOM.nextBytes(value);
		return HexFormat.of().formatHex(value);
	}
}
