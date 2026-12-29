package com.lavrox.ipwho;

import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.DelegatingWebMvcConfiguration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurationSupport;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Sets the starter up in a servlet web application. */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(IpwhoProperties.class)
public class IpwhoAutoConfiguration {

	@Bean
	@ConditionalOnMissingBean
	IpwhoTransport ipwhoTransport() {
		return new JdkIpwhoTransport();
	}

	@Bean
	@ConditionalOnMissingBean
	IpwhoClient ipwhoClient(IpwhoProperties properties, Environment environment, IpwhoTransport transport,
			ObjectProvider<IpwhoErrorHandler> errorHandler) {
		String key = (properties.getApiKey() != null) ? properties.getApiKey()
				: environment.getProperty("IPWHO_API_KEY");
		return new IpwhoClient(key, properties.getTimeout(), properties.getCacheTtl(), properties.getMaxEntries(),
				transport, errorHandler.getIfAvailable());
	}

	@Bean
	FilterRegistrationBean<IpwhoFilter> ipwhoFilterRegistration(IpwhoClient client, IpwhoProperties properties,
			Environment environment, ObjectProvider<IpwhoClientIpResolver> clientIp, ObjectProvider<IpwhoSkip> skip,
			ObjectProvider<IpwhoRefusalHandler> refusalHandler) {
		IpwhoFilter filter = new IpwhoFilter(client, clientIp.getIfAvailable(), skip.getIfAvailable(),
				refusalHandler.getIfAvailable(), rules(properties, environment));
		FilterRegistrationBean<IpwhoFilter> registration = new FilterRegistrationBean<>(filter);
		registration.setOrder(IpwhoFilter.ORDER);
		return registration;
	}

	private static List<Rule> rules(IpwhoProperties properties, Environment environment) {
		List<Rule> rules = new ArrayList<>();
		boolean unknown = properties.isBlockUnknown();
		int status = properties.getRefusalStatus();
		if (properties.getBlockCountries() != null) {
			rules.add(Rule.block(properties.getBlockCountries(), "ipwho.block-countries").with(unknown, status));
		}
		// Set but empty (an unset variable, for example) must not quietly mean "no rule".
		if (properties.getAllowCountries() != null || environment.containsProperty("ipwho.allow-countries")) {
			List<String> allowed = (properties.getAllowCountries() != null) ? properties.getAllowCountries()
					: List.of();
			rules.add(Rule.allow(allowed, "ipwho.allow-countries").with(unknown, status));
		}
		return rules;
	}

	@Configuration(proxyBeanMethods = false)
	@ConditionalOnClass(name = "org.springframework.web.servlet.DispatcherServlet")
	static class Mvc {

		@Bean
		IpwhoAnnotationInterceptor ipwhoAnnotationInterceptor() {
			return new IpwhoAnnotationInterceptor();
		}

		@Bean
		WebMvcConfigurer ipwhoWebMvcConfigurer(IpwhoAnnotationInterceptor interceptor) {
			return new WebMvcConfigurer() {
				@Override
				public void addInterceptors(InterceptorRegistry registry) {
					registry.addInterceptor(interceptor).order(Ordered.HIGHEST_PRECEDENCE);
				}

				@Override
				public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
					resolvers.add(new IpwhoInfoArgumentResolver());
				}
			};
		}

		/**
		 * Puts the {@link IpwhoInfo} resolver first on every handler adapter. Spring MVC
		 * would otherwise fill such a parameter from the query string wherever the
		 * resolver is missing (an app that extends WebMvcConfigurationSupport) or an
		 * earlier one claims it (@ModelAttribute).
		 */
		@Bean
		static BeanPostProcessor ipwhoInfoResolverRegistrar() {
			return new BeanPostProcessor() {
				@Override
				public Object postProcessAfterInitialization(Object bean, String beanName) {
					if (bean instanceof RequestMappingHandlerAdapter adapter) {
						List<HandlerMethodArgumentResolver> resolvers = new ArrayList<>();
						resolvers.add(new IpwhoInfoArgumentResolver());
						if (adapter.getArgumentResolvers() != null) {
							resolvers.addAll(adapter.getArgumentResolvers());
						}
						adapter.setArgumentResolvers(resolvers);
					}
					return bean;
				}
			};
		}

		/** Checks every annotation at start, and that the annotations can run at all. */
		@Bean
		SmartInitializingSingleton ipwhoRuleCheck(ObjectProvider<RequestMappingHandlerMapping> mappings,
				ObjectProvider<WebMvcConfigurationSupport> configurations, IpwhoAnnotationInterceptor interceptor) {
			return () -> {
				long guarded = mappings.stream()
					.flatMap((mapping) -> mapping.getHandlerMethods().values().stream())
					.filter((method) -> !interceptor.rulesFor(method).isEmpty())
					.count();
				// A class that extends WebMvcConfigurationSupport ignores every WebMvcConfigurer.
				if (guarded > 0 && configurations.stream()
					.anyMatch((configuration) -> !(configuration instanceof DelegatingWebMvcConfiguration))) {
					throw new IllegalStateException("ipwho: @BlockCountries and @AllowCountries would be ignored, "
							+ "because your app extends WebMvcConfigurationSupport. Implement WebMvcConfigurer "
							+ "instead.");
				}
			};
		}

	}

}
