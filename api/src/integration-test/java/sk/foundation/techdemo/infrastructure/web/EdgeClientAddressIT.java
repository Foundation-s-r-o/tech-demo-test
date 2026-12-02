package sk.foundation.techdemo.infrastructure.web;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import sk.foundation.techdemo.TechDemoApplication;

/**
 * The azure profile takes the client address from Front Door's X-Azure-ClientIP header (real Tomcat,
 * random port). The password reset limit of 5 requests per source shows which address the app uses:
 * the sixth request from one forwarded address is limited, a request from another one is not.
 */
@SpringBootTest(classes = TechDemoApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles({ "it", "azure" })
@TestPropertySource(properties =
		"spring.datasource.url=jdbc:h2:mem:edgeclientaddressit;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE")
class EdgeClientAddressIT {

	@LocalServerPort
	private int port;

	@Test
	void theForwardedClientAddressKeysTheRateLimit() throws Exception {
		CookieManager cookies = new CookieManager();
		HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
		client.send(HttpRequest.newBuilder(uri("/api/auth/csrf")).build(), HttpResponse.BodyHandlers.discarding());
		String csrf = cookies.getCookieStore().getCookies().stream()
				.filter(c -> "XSRF-TOKEN".equals(c.getName())).map(HttpCookie::getValue).findFirst().orElseThrow();

		for (int i = 0; i < 5; i++) {
			assertEquals(202, resetRequest(client, csrf, "203.0.113.10"));
		}
		assertEquals(429, resetRequest(client, csrf, "203.0.113.10"));
		assertEquals(202, resetRequest(client, csrf, "203.0.113.11"));
	}

	private int resetRequest(HttpClient client, String csrf, String clientIp) throws Exception {
		HttpRequest request = HttpRequest.newBuilder(uri("/api/auth/password-reset/request"))
				.header("Content-Type", "application/json")
				.header("X-XSRF-TOKEN", csrf)
				.header("X-Azure-ClientIP", clientIp)
				.POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"nobody@example.org\"}"))
				.build();
		return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
	}

	private URI uri(String path) {
		return URI.create("http://localhost:" + port + path);
	}
}
