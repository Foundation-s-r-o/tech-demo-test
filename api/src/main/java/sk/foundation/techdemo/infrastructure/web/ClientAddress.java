package sk.foundation.techdemo.infrastructure.web;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Client address of the current HTTP request, for audit records. The servlet container resolves
 * proxy headers only when {@code server.forward-headers-strategy} trusts the proxy.
 */
public final class ClientAddress {

	private ClientAddress() {
	}

	/** Returns the remote address, or null outside an HTTP request (scheduled jobs, startup). */
	public static String current() {
		RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
		if (attributes instanceof ServletRequestAttributes servlet) {
			return servlet.getRequest().getRemoteAddr();
		}
		return null;
	}
}
