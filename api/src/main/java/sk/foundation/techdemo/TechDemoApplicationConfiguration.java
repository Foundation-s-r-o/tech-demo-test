package sk.foundation.techdemo;

import java.time.Clock;

import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@Configuration
@EntityScan("sk.foundation.techdemo.*")
@EnableJpaRepositories(basePackages = "sk.foundation.techdemo")
public class TechDemoApplicationConfiguration {

	/** The time source for code that must be testable against a fixed time. */
	@Bean
	public Clock clock() {
		return Clock.systemDefaultZone();
	}

}
