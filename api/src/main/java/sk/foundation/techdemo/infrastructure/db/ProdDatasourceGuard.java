package sk.foundation.techdemo.infrastructure.db;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

/**
 * Stops a {@code prod} start that has no production datasource. The base configuration points at
 * the embedded H2 file with a blank password, and {@code prod} must never inherit it. The check runs
 * as a bean factory post-processor, so it fails before the DataSource or Flyway can touch H2.
 * The PostgreSQL profile (TASKS.md task 6) supplies the real datasource.
 */
@Configuration(proxyBeanMethods = false)
@Profile("prod")
public class ProdDatasourceGuard {

	static final String URL = "spring.datasource.url";
	static final String USERNAME = "spring.datasource.username";
	static final String PASSWORD = "spring.datasource.password";

	@Bean
	static BeanFactoryPostProcessor prodDatasourceCheck(Environment environment) {
		return beanFactory -> {
			List<String> problems = problems(environment.getProperty(URL), environment.getProperty(USERNAME),
					environment.getProperty(PASSWORD));
			if (!problems.isEmpty()) {
				throw new IllegalStateException("The prod profile needs a production datasource: "
						+ String.join("; ", problems)
						+ ". Set APP_DATASOURCE_URL, APP_DATASOURCE_USERNAME and APP_DATASOURCE_PASSWORD.");
			}
		};
	}

	/** Returns one message per missing or unsafe datasource setting; empty when the settings are usable. */
	static List<String> problems(String url, String username, String password) {
		List<String> problems = new ArrayList<>();
		if (url == null || url.isBlank()) {
			problems.add("the datasource URL is not set");
		} else if (url.toLowerCase(Locale.ROOT).startsWith("jdbc:h2:")) {
			problems.add("the embedded H2 database is not allowed");
		}
		if (username == null || username.isBlank()) {
			problems.add("the datasource username is not set");
		}
		if (password == null || password.isBlank()) {
			problems.add("the datasource password is not set");
		}
		return problems;
	}
}
