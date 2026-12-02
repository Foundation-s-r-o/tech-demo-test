package sk.foundation.techdemo.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import sk.foundation.techdemo.BaseIT;

/**
 * Authorization-matrix sweep: every endpoint of the application against every registry role and an
 * anonymous caller, compared with the expected matrix below. The matrix is the machine-checked
 * form of the SECURITY.md "Authorization matrix" table; change both together.
 *
 * <p>Two checks per endpoint:
 * <ol>
 * <li>HTTP, anonymous: every non-public endpoint answers 401 (filter chain).</li>
 * <li>Method security, per role: the controller method is called through its Spring proxy with
 * empty arguments. An {@link AuthorizationDeniedException} means "denied"; any other outcome means the
 * authorization check passed. A real HTTP call cannot show this for write endpoints, because request
 * body validation runs before {@code @PreAuthorize}.</li>
 * </ol>
 * A new endpoint without a matrix entry fails the test, so that every endpoint gets a decision.
 */
@TestPropertySource(properties =
		"spring.datasource.url=jdbc:h2:mem:authorizationmatrixit;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE")
class AuthorizationMatrixIT extends BaseIT {

	private static final Set<String> PUBLIC = Set.of();
	private static final Set<String> ANY_ROLE = roles(Role.values());
	private static final Set<String> WRITE = roles(Role.CLERK, Role.SUPERVISOR);
	private static final Set<String> READ = roles(Role.CLERK, Role.SUPERVISOR, Role.DPO_OFFICER);
	private static final Set<String> AMEND = roles(Role.SUPERVISOR);
	private static final Set<String> DPO = roles(Role.DPO_OFFICER);
	private static final Set<String> AUDIT = roles(Role.DPO_OFFICER, Role.SECURITY_AUDITOR);

	/** Endpoints without authentication. */
	private static final Set<String> PUBLIC_ENDPOINTS = Set.of(
			"GET /api/auth/csrf",
			"POST /api/auth/login",
			"POST /api/auth/password-reset/request",
			"POST /api/auth/password-reset/confirm");

	private static final Map<String, Set<String>> EXPECTED = new TreeMap<>(Map.ofEntries(
			Map.entry("GET /api/auth/csrf", PUBLIC),
			Map.entry("POST /api/auth/login", PUBLIC),
			Map.entry("POST /api/auth/password-reset/request", PUBLIC),
			Map.entry("POST /api/auth/password-reset/confirm", PUBLIC),
			Map.entry("GET /api/auth/currentuser", ANY_ROLE),
			Map.entry("POST /api/auth/logout", ANY_ROLE),
			Map.entry("GET /api/codelists", ANY_ROLE),
			Map.entry("GET /api/codelists/{codelist}/items", ANY_ROLE),
			Map.entry("POST /api/persons", WRITE),
			Map.entry("GET /api/persons", READ),
			Map.entry("GET /api/persons/{uid}", READ),
			Map.entry("GET /api/persons/{uid}/pdf", WRITE),
			Map.entry("POST /api/persons/{uid}/details", WRITE),
			Map.entry("GET /api/persons/{uid}/details", READ),
			Map.entry("POST /api/persons/{uid}/addresses", WRITE),
			Map.entry("GET /api/persons/{uid}/addresses", READ),
			Map.entry("POST /api/persons/{uid}/religion", WRITE),
			Map.entry("GET /api/persons/{uid}/religion", READ),
			Map.entry("POST /api/births", WRITE),
			Map.entry("POST /api/births/{id}/amendments", AMEND),
			Map.entry("GET /api/births/{id}", READ),
			Map.entry("POST /api/marriages", WRITE),
			Map.entry("POST /api/marriages/{id}/amendments", AMEND),
			Map.entry("POST /api/marriages/{id}/dissolutions", WRITE),
			Map.entry("GET /api/marriages/{id}", READ),
			Map.entry("POST /api/deaths", WRITE),
			Map.entry("POST /api/deaths/{id}/amendments", AMEND),
			Map.entry("GET /api/deaths/{id}", READ),
			Map.entry("POST /api/deaths/{id}/medical", WRITE),
			Map.entry("GET /api/deaths/{id}/medical", READ),
			Map.entry("POST /api/gdpr/requests", DPO),
			Map.entry("GET /api/gdpr/requests", DPO),
			Map.entry("PUT /api/gdpr/requests/{id}", DPO),
			Map.entry("POST /api/gdpr/consents", READ),
			Map.entry("GET /api/gdpr/consents", READ),
			Map.entry("POST /api/gdpr/consents/{id}/withdrawal", READ),
			Map.entry("POST /api/gdpr/disclosures", DPO),
			Map.entry("GET /api/gdpr/disclosures", DPO),
			Map.entry("GET /api/gdpr/persons/{uid}/export", DPO),
			Map.entry("GET /api/audit/events", AUDIT),
			Map.entry("GET /api/audit/access-log", AUDIT),
			Map.entry("GET /api/audit/chain/verification", AUDIT),
			Map.entry("GET /api/agency/persons/{uid}", roles(Role.AGENCY_READER)),
			Map.entry("GET /api/me", roles(Role.CITIZEN)),
			Map.entry("GET /api/me/access-log", roles(Role.CITIZEN))));

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping handlerMapping;
	@Autowired
	private PlatformTransactionManager transactionManager;

	@AfterEach
	void clearSecurityContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void everyEndpointHasAMatrixEntry() {
		Set<String> actual = endpoints().keySet();
		assertEquals(new TreeSet<>(EXPECTED.keySet()), new TreeSet<>(actual),
				"The endpoint list and the authorization matrix differ; classify every endpoint");
	}

	@Test
	void anonymousCallersGet401OnEveryProtectedEndpoint() throws Exception {
		List<String> wrong = new ArrayList<>();
		for (String endpoint : endpoints().keySet()) {
			if (PUBLIC_ENDPOINTS.contains(endpoint)) {
				continue;
			}
			String[] parts = endpoint.split(" ", 2);
			String path = parts[1].replaceAll("\\{[^}]+}", "x");
			int status = mockMvc.perform(request(HttpMethod.valueOf(parts[0]), path).with(csrf()))
					.andReturn().getResponse().getStatus();
			if (status != 401) {
				wrong.add(endpoint + " -> " + status);
			}
		}
		assertTrue(wrong.isEmpty(), "Anonymous access not rejected with 401: " + wrong);
	}

	@Test
	void everyRoleGetsExactlyTheExpectedEndpoints() {
		List<String> wrong = new ArrayList<>();
		endpoints().forEach((endpoint, handler) -> {
			if (PUBLIC_ENDPOINTS.contains(endpoint)) {
				return;
			}
			Set<String> allowed = new TreeSet<>();
			for (Role role : Role.values()) {
				if (passesMethodSecurity(handler, role)) {
					allowed.add(role.name());
				}
			}
			if (!allowed.equals(EXPECTED.get(endpoint))) {
				wrong.add(endpoint + " allows " + allowed + ", expected " + EXPECTED.get(endpoint));
			}
		});
		assertTrue(wrong.isEmpty(), "Authorization matrix mismatch:\n" + String.join("\n", wrong));
	}

	private Map<String, HandlerMethod> endpoints() {
		Map<String, HandlerMethod> result = new TreeMap<>();
		for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : handlerMapping.getHandlerMethods().entrySet()) {
			if (!entry.getValue().getBeanType().getPackageName().startsWith("sk.foundation.techdemo")) {
				continue;
			}
			RequestMappingInfo info = entry.getKey();
			for (var method : info.getMethodsCondition().getMethods()) {
				for (String pattern : info.getPatternValues()) {
					result.put(method.name() + " " + pattern, entry.getValue());
				}
			}
		}
		return result;
	}

	/** Calls the controller method through its proxy as the role; rolls back any database change. */
	private boolean passesMethodSecurity(HandlerMethod handler, Role role) {
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				"sweep-" + role.name(), null, List.of(new SimpleGrantedAuthority(role.authority()))));
		Object bean = context.getBean(handler.getBeanType());
		Method method = handler.getMethod();
		Object[] args = Arrays.stream(method.getParameterTypes()).map(AuthorizationMatrixIT::emptyValue).toArray();
		TransactionTemplate rollback = new TransactionTemplate(transactionManager);
		Boolean passed = rollback.execute(status -> {
			status.setRollbackOnly();
			try {
				method.invoke(bean, args);
				return true;
			} catch (InvocationTargetException e) {
				// Method security throws AuthorizationDeniedException. A plain AccessDeniedException comes
				// from the service after the check (for example a citizen without a person link).
				return !(e.getCause() instanceof AuthorizationDeniedException);
			} catch (IllegalAccessException e) {
				throw new IllegalStateException(e);
			}
		});
		return Boolean.TRUE.equals(passed);
	}

	private static Object emptyValue(Class<?> type) {
		if (!type.isPrimitive()) {
			return null;
		}
		if (type == boolean.class) {
			return false;
		}
		if (type == long.class) {
			return 0L;
		}
		if (type == double.class) {
			return 0d;
		}
		return 0;
	}

	private static Set<String> roles(Role... roles) {
		return Arrays.stream(roles).map(Role::name).collect(Collectors.toCollection(TreeSet::new));
	}
}
