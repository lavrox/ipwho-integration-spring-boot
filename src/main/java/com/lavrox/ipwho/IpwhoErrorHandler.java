package com.lavrox.ipwho;

/** Receives failed lookups. Declare a bean of this type to replace the default, which logs a warning. */
@FunctionalInterface
public interface IpwhoErrorHandler {

	/**
	 * Called once for each failed lookup, on the request's thread. Anything it throws is ignored.
	 * @param error what went wrong
	 */
	void onError(IpwhoError error);

}
