package com.lavrox.ipwho;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Makes the HTTP call. Declare a bean of this type for tests or an outbound proxy.
 * It must not follow redirects: the headers hold your API key.
 */
@FunctionalInterface
public interface IpwhoTransport {

	/**
	 * Sends one GET request.
	 * @param uri the address to call
	 * @param headers the headers to send, one of which is the API key
	 * @param timeout the time limit for the whole call
	 * @return the reply, whatever its status
	 */
	CompletableFuture<Response> get(URI uri, Map<String, String> headers, Duration timeout);

	/**
	 * A reply.
	 *
	 * @param status the HTTP status
	 * @param body the body as text
	 */
	record Response(int status, String body) {
	}

}
