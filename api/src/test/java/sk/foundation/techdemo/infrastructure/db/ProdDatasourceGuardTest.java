package sk.foundation.techdemo.infrastructure.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class ProdDatasourceGuardTest {

	private static final String TEST_PASSWORD = "not-a-real-password";

	@Test
	void rejectsMissingSettings() {
		// given / when
		List<String> problems = ProdDatasourceGuard.problems(null, " ", "");

		// then
		assertEquals(List.of("the datasource URL is not set", "the datasource username is not set",
				"the datasource password is not set"), problems);
	}

	@Test
	void rejectsEmbeddedH2() {
		// given / when
		List<String> problems = ProdDatasourceGuard.problems("JDBC:H2:file:./data/techdemo", "sa", TEST_PASSWORD);

		// then
		assertEquals(List.of("the embedded H2 database is not allowed"), problems);
	}

	@Test
	void acceptsCompleteExternalDatasource() {
		// given / when
		List<String> problems = ProdDatasourceGuard.problems("jdbc:postgresql://db:5432/registry", "registry",
				TEST_PASSWORD);

		// then
		assertTrue(problems.isEmpty());
	}
}
