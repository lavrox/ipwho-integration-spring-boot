package com.lavrox.ipwho;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** The default transport, on the JDK's {@link HttpClient}. */
public final class JdkIpwhoTransport implements IpwhoTransport {

	private final HttpClient client;

	/** Uses a client of its own. */
	public JdkIpwhoTransport() {
		this(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build());
	}

	/**
	 * Uses your client, for example one with a proxy.
	 * @param client a client that never follows redirects
	 */
	public JdkIpwhoTransport(HttpClient client) {
		if (client.followRedirects() != HttpClient.Redirect.NEVER) {
			throw new IllegalArgumentException(
					"ipwho: the HttpClient must use Redirect.NEVER, so the API key can't be sent anywhere else");
		}
		this.client = client;
	}

	@Override
	public CompletableFuture<Response> get(URI uri, Map<String, String> headers, Duration timeout) {
		HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(timeout).GET();
		headers.forEach(request::header);
		CompletableFuture<HttpResponse<String>> sent = this.client.sendAsync(request.build(),
				HttpResponse.BodyHandlers.ofString());
		CompletableFuture<Response> reply = sent
			.thenApply((response) -> new Response(response.statusCode(), response.body()));
		// Cancelling the derived future would leave the connection open.
		reply.whenComplete((response, failure) -> {
			if (reply.isCancelled()) {
				sent.cancel(true);
			}
		});
		return reply;
	}

}
