package sk.foundation.techdemo.infrastructure.db;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;

import sk.foundation.techdemo.TechDemoApplication;

/**
 * Starts the real application under the {@code prod} profile and asserts that it refuses to run
 * without a production datasource. The start must fail before Flyway touches any database.
 */
class ProdProfileStartupIT {

	@Test
	void prodWithoutDatasourceFailsAtStartup() {
		// given / when
		IllegalStateException failure = assertThrows(IllegalStateException.class, () -> start());

		// then
		assertTrue(failure.getMessage().contains("the datasource URL is not set"), failure.getMessage());
	}

	@Test
	void prodWithEmbeddedH2FailsAtStartup() {
		// given / when
		IllegalStateException failure = assertThrows(IllegalStateException.class,
				() -> start("APP_DATASOURCE_URL=jdbc:h2:mem:prod-guard", "APP_DATASOURCE_USERNAME=sa",
						"APP_DATASOURCE_PASSWORD=not-a-real-password"));

		// then
		assertTrue(failure.getMessage().contains("the embedded H2 database is not allowed"), failure.getMessage());
	}

	private static void start(String... properties) {
		new SpringApplicationBuilder(TechDemoApplication.class)
				.profiles("prod")
				.properties("server.port=0")
				.properties(properties)
				.run()
				.close();
	}
}
