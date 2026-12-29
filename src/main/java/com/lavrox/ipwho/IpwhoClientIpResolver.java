package com.lavrox.ipwho;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Where the visitor's address comes from. Declare a bean of this type to replace the default,
 * which is {@link HttpServletRequest#getRemoteAddr()}.
 */
@FunctionalInterface
public interface IpwhoClientIpResolver {

	/**
	 * Returns the visitor's address.
	 * @param request the current request
	 * @return an IP address, or null
	 */
	String resolve(HttpServletRequest request);

}
