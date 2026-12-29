package com.lavrox.ipwho;

import java.util.Arrays;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.web.servlet.HandlerInterceptor;

/**
 * A country rule for a group of paths, matched by Spring MVC itself:
 *
 * <pre>
 * registry.addInterceptor(CountryRule.block("AQ")).addPathPatterns("/shop/**");
 * </pre>
 *
 * For one controller or method, use {@link BlockCountries} or {@link AllowCountries}.
 */
public final class CountryRule implements HandlerInterceptor {

	private final Rule rule;

	private CountryRule(Rule rule) {
		this.rule = rule;
	}

	/**
	 * Refuses visitors from the listed countries.
	 * @param countries two-letter country codes
	 * @return the rule
	 */
	public static CountryRule block(String... countries) {
		return new CountryRule(Rule.block(Arrays.asList(countries), "CountryRule.block"));
	}

	/**
	 * Lets through only visitors from the listed countries, and, unless
	 * {@link #blockUnknown()} is used, visitors whose country is unknown.
	 * @param countries two-letter country codes, at least one
	 * @return the rule
	 */
	public static CountryRule allow(String... countries) {
		return new CountryRule(Rule.allow(Arrays.asList(countries), "CountryRule.allow"));
	}

	/**
	 * Also refuses visitors whose country is unknown.
	 * @return a new rule
	 */
	public CountryRule blockUnknown() {
		return new CountryRule(this.rule.with(true, this.rule.status()));
	}

	/**
	 * Changes the status of a refusal from 403.
	 * @param status from 400 to 599
	 * @return a new rule
	 */
	public CountryRule status(int status) {
		return new CountryRule(this.rule.with(this.rule.blockUnknown(), status));
	}

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
			throws Exception {
		return this.rule.enforce(request, response);
	}

}
