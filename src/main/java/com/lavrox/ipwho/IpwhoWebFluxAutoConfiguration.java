package com.lavrox.ipwho;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;

/**
 * Stops a WebFlux application at start: the filter and the country rules here are for
 * Spring MVC, and would silently do nothing.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
public class IpwhoWebFluxAutoConfiguration {

	IpwhoWebFluxAutoConfiguration() {
		throw new IllegalStateException("ipwho-spring-boot-starter works with Spring MVC (servlet) applications "
				+ "only. In a WebFlux application its country rules would not run, so remove the dependency.");
	}

}
