package sk.foundation.techdemo.infrastructure.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

import java.io.IOException;

@Configuration
public class WebConfiguration implements WebMvcConfigurer {

	// CORS is configured in SecurityConfig#corsConfigurationSource and registered in the security
	// filter chain (.cors(...)), so preflight is handled before authorization. Do not also define
	// addCorsMappings here — the security-chain CORS is the single source of truth.

	@Override
	public void addResourceHandlers(ResourceHandlerRegistry registry) {
		// The release JAR carries the SPA build under classpath:/static (Maven profile bundle-ui).
		registry.addResourceHandler("/**")
				.addResourceLocations("classpath:/static/")
				.resourceChain(true)
				.addResolver(new PathResourceResolver() {

					@Override
					protected Resource getResource(String resourcePath, Resource location) throws IOException {
						Resource resource = location.createRelative(resourcePath);
						if (resource.exists() && resource.isReadable()) {
							return resource;
						}
						// SPA history fallback: a client-side route gets index.html. API and actuator
						// paths never do, so that an unknown endpoint stays a 404.
						if (isServerPath(resourcePath)) {
							return null;
						}
						Resource index = location.createRelative("index.html");
						return index.exists() ? index : null;
					}
				});
	}

	static boolean isServerPath(String resourcePath) {
		return resourcePath.startsWith("api/") || resourcePath.startsWith("actuator/")
				|| resourcePath.startsWith("v3/") || resourcePath.startsWith("swagger-ui/");
	}
}
