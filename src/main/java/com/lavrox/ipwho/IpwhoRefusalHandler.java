package com.lavrox.ipwho;

import java.io.IOException;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Sends your own response to a refused visitor. Declare a bean of this type to replace the
 * default. The status and {@code Cache-Control: private, no-store} are already set, and the
 * request never goes further, whatever this method does.
 */
@FunctionalInterface
public interface IpwhoRefusalHandler {

	/**
	 * Writes the response to a refused request.
	 * @param request the refused request
	 * @param response the response, with the rule's status already set
	 * @param info what is known about the visitor
	 * @throws IOException if writing fails
	 * @throws ServletException if a forward fails
	 */
	void refuse(HttpServletRequest request, HttpServletResponse response, IpwhoInfo info)
			throws IOException, ServletException;

}
