package com.lavrox.ipwho;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** One block or allow list, and what it does with a request. */
record Rule(Set<String> codes, boolean allowList, boolean blockUnknown, int status) {

	/** Where the filter leaves the application's refusal handler for the interceptors. */
	static final String HANDLER_ATTRIBUTE = IpwhoRefusalHandler.class.getName();

	static final String REFUSAL = "Sorry, this is not available in your country.";

	Rule {
		if (status < 400 || status > 599) {
			throw new IllegalArgumentException(
					"ipwho: a refusal status must be from 400 to 599 (use an IpwhoRefusalHandler to redirect)");
		}
	}

	static Rule block(Iterable<String> codes, String name) {
		return new Rule(countries(codes, name), false, false, 403);
	}

	static Rule allow(Iterable<String> codes, String name) {
		Set<String> set = countries(codes, name);
		if (set.isEmpty()) {
			throw new IllegalArgumentException(
					"ipwho: " + name + ": the list is empty, which would block every country");
		}
		return new Rule(set, true, false, 403);
	}

	Rule with(boolean refuseUnknown, int refusalStatus) {
		return new Rule(this.codes, this.allowList, refuseUnknown, refusalStatus);
	}

	private static Set<String> countries(Iterable<String> values, String name) {
		Set<String> set = new LinkedHashSet<>();
		for (String value : values) {
			String text = (value != null) ? value.trim() : "";
			if (text.isEmpty()) {
				continue;
			}
			// Checked before upper-casing: "ß" would become "SS", which is a country.
			if (!text.matches("[A-Za-z]{2}")) {
				throw new IllegalArgumentException(
						"ipwho: " + name + ": \"" + value + "\" is not a two-letter country code");
			}
			String code = text.toUpperCase(Locale.ROOT);
			if (code.equals("UK")) {
				throw new IllegalArgumentException("ipwho: " + name + ": use \"GB\" for the United Kingdom");
			}
			if (code.equals("EU")) {
				throw new IllegalArgumentException(
						"ipwho: " + name + ": \"EU\" is not a country. List each one, or check IpwhoInfo.isEu()");
			}
			set.add(code);
		}
		return Set.copyOf(set);
	}

	boolean permits(String countryCode) {
		if (countryCode == null) {
			return !this.blockUnknown;
		}
		return this.codes.contains(countryCode.toUpperCase(Locale.ROOT)) == this.allowList;
	}

	/** Returns true to let the request on; otherwise the response has been written. */
	boolean enforce(HttpServletRequest request, HttpServletResponse response) throws IOException, ServletException {
		IpwhoInfo info = IpwhoInfo.from(request).orElse(null);
		if (info == null) {
			// An error page for a request that never reached the filter: keep its status, show nothing.
			if (request.getDispatcherType() == DispatcherType.ERROR) {
				return false;
			}
			throw new IllegalStateException("ipwho: a country rule ran without the lookup, so the request was "
					+ "not let through. Check that the ipwho filter runs (in MockMvc, don't turn filters off).");
		}
		if (permits(info.countryCode())) {
			return true;
		}
		response.setStatus(this.status);
		response.setHeader("Cache-Control", "private, no-store");
		if (request.getAttribute(HANDLER_ATTRIBUTE) instanceof IpwhoRefusalHandler handler) {
			handler.refuse(request, response, info);
		}
		else {
			response.setContentType("text/plain;charset=UTF-8");
			response.getWriter().write(REFUSAL);
		}
		return false;
	}

}
