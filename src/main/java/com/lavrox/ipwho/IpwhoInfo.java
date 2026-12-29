package com.lavrox.ipwho;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.servlet.ServletRequest;

/**
 * What is known about a request's visitor. A field that is not known is null.
 *
 * @param ip the public address that was looked up
 * @param countryCode two-letter country code
 * @param country country name
 * @param isEu is the country in the EU; null when there is no country code
 * @param currency currency code of the country
 * @param timezone IANA time zone name
 * @param isVpn VPN flag
 * @param isTor Tor flag
 * @param data the API's "data" object with its own key names, without timezone.current_time
 * @param error why there is no answer, or null when there is one
 */
public record IpwhoInfo(String ip, String countryCode, String country, Boolean isEu, String currency,
		String timezone, Boolean isVpn, Boolean isTor, Map<String, Object> data, String error) {

	static final String ATTRIBUTE = IpwhoInfo.class.getName();

	/**
	 * Returns what was found for this request, or nothing when the ipwho filter did not run.
	 * @param request the current request
	 * @return the visitor's information
	 */
	public static Optional<IpwhoInfo> from(ServletRequest request) {
		return Optional.ofNullable((IpwhoInfo) request.getAttribute(ATTRIBUTE));
	}

	static IpwhoInfo unanswered(String ip, String error) {
		return new IpwhoInfo(ip, null, null, null, null, null, null, null, null, error);
	}

	static IpwhoInfo answered(Map<?, ?> reply) {
		Map<String, Object> data = copy(reply);
		Map<?, ?> geo = object(data.get("geoLocation"));
		Map<?, ?> zone = object(data.get("timezone"));
		Map<?, ?> money = object(data.get("currency"));
		Map<?, ?> security = object(data.get("security"));
		String countryCode = text(geo.get("countryCode"));
		// With no country the API can still say is_in_eu: true, so it is not trusted.
		Boolean isEu = (countryCode != null) ? flag(geo.get("is_in_eu")) : null;
		return new IpwhoInfo(null, countryCode, text(geo.get("country")), isEu, text(money.get("code")),
				text(zone.get("time_zone")), flag(security.get("isVpn")), flag(security.get("isTor")), data, null);
	}

	IpwhoInfo withIp(String address) {
		return new IpwhoInfo(address, countryCode, country, isEu, currency, timezone, isVpn, isTor, data, error);
	}

	/** A read-only copy, so one request can't change what the next one reads from the cache. */
	private static Map<String, Object> copy(Map<?, ?> source) {
		Map<String, Object> copy = new LinkedHashMap<>();
		source.forEach((key, value) -> {
			String name = String.valueOf(key);
			Object kept = frozen(value);
			// current_time is the time of the lookup; kept in a cache it would be wrong.
			if (name.equals("timezone") && kept instanceof Map<?, ?> zone && zone.containsKey("current_time")) {
				Map<Object, Object> without = new LinkedHashMap<>(zone);
				without.remove("current_time");
				kept = Collections.unmodifiableMap(without);
			}
			copy.put(name, kept);
		});
		return Collections.unmodifiableMap(copy);
	}

	private static Object frozen(Object value) {
		if (value instanceof Map<?, ?> map) {
			Map<String, Object> copy = new LinkedHashMap<>();
			map.forEach((key, item) -> copy.put(String.valueOf(key), frozen(item)));
			return Collections.unmodifiableMap(copy);
		}
		if (value instanceof List<?> list) {
			List<Object> copy = new ArrayList<>();
			list.forEach((item) -> copy.add(frozen(item)));
			return Collections.unmodifiableList(copy);
		}
		return value;
	}

	private static Map<?, ?> object(Object value) {
		return (value instanceof Map<?, ?> map) ? map : Map.of();
	}

	private static String text(Object value) {
		return (value instanceof String string && !string.isEmpty()) ? string : null;
	}

	private static Boolean flag(Object value) {
		return (value instanceof Boolean bool) ? bool : null;
	}

}
