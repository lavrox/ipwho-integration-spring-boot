package com.lavrox.ipwho;

import jakarta.servlet.http.HttpServletRequest;

/** Which requests get no lookup. Declare a bean of this type to skip some. */
@FunctionalInterface
public interface IpwhoSkip {

	/**
	 * Returns true to make no lookup. Country rules then treat the country as unknown.
	 * @param request the current request
	 * @return whether to skip it
	 */
	boolean skip(HttpServletRequest request);

}
