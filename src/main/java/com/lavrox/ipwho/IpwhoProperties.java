package com.lavrox.ipwho;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code ipwho.*} properties. */
@ConfigurationProperties("ipwho")
public class IpwhoProperties {

	/**
	 * API key, sent in the X-API-Key header. Defaults to the IPWHO_API_KEY environment
	 * variable.
	 */
	private String apiKey;

	/**
	 * Longest a request waits for a lookup.
	 */
	private Duration timeout = Duration.ofMillis(1500);

	/**
	 * How long an answer is kept.
	 */
	private Duration cacheTtl = Duration.ofHours(24);

	/**
	 * Most addresses kept in memory.
	 */
	private int maxEntries = 10_000;

	/**
	 * Countries refused on every request.
	 */
	private List<String> blockCountries;

	/**
	 * The only countries let through, on every request.
	 */
	private List<String> allowCountries;

	/**
	 * Whether the application-wide lists also refuse visitors whose country is unknown.
	 */
	private boolean blockUnknown;

	/**
	 * Status of a refusal by the application-wide lists.
	 */
	private int refusalStatus = 403;

	public String getApiKey() {
		return this.apiKey;
	}

	public void setApiKey(String apiKey) {
		this.apiKey = apiKey;
	}

	public Duration getTimeout() {
		return this.timeout;
	}

	public void setTimeout(Duration timeout) {
		this.timeout = timeout;
	}

	public Duration getCacheTtl() {
		return this.cacheTtl;
	}

	public void setCacheTtl(Duration cacheTtl) {
		this.cacheTtl = cacheTtl;
	}

	public int getMaxEntries() {
		return this.maxEntries;
	}

	public void setMaxEntries(int maxEntries) {
		this.maxEntries = maxEntries;
	}

	public List<String> getBlockCountries() {
		return this.blockCountries;
	}

	public void setBlockCountries(List<String> blockCountries) {
		this.blockCountries = blockCountries;
	}

	public List<String> getAllowCountries() {
		return this.allowCountries;
	}

	public void setAllowCountries(List<String> allowCountries) {
		this.allowCountries = allowCountries;
	}

	public boolean isBlockUnknown() {
		return this.blockUnknown;
	}

	public void setBlockUnknown(boolean blockUnknown) {
		this.blockUnknown = blockUnknown;
	}

	public int getRefusalStatus() {
		return this.refusalStatus;
	}

	public void setRefusalStatus(int refusalStatus) {
		this.refusalStatus = refusalStatus;
	}

}
