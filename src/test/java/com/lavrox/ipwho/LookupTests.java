package com.lavrox.ipwho;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import com.lavrox.ipwho.Support.App;
import com.lavrox.ipwho.Support.FakeApi;

import static com.lavrox.ipwho.Support.GERMANY;
import static com.lavrox.ipwho.Support.later;
import static com.lavrox.ipwho.Support.reply;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What a lookup finds, keeps and reports. */
class LookupTests {

	private final List<IpwhoError> errors = new CopyOnWriteArrayList<>();

	private IpwhoClient client(IpwhoTransport api) {
		return client(api, Duration.ofMillis(1500), Duration.ofHours(24), 10_000);
	}

	private IpwhoClient client(IpwhoTransport api, Duration timeout, Duration ttl, int entries) {
		return new IpwhoClient("test-key", timeout, ttl, entries, api, this.errors::add);
	}

	private static void sleep(long millis) {
		try {
			Thread.sleep(millis);
		}
		catch (InterruptedException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static <T> List<T> together(int count, Supplier<T> task) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(count);
		try {
			CountDownLatch go = new CountDownLatch(1);
			List<CompletableFuture<T>> running = new ArrayList<>();
			for (int i = 0; i < count; i++) {
				running.add(CompletableFuture.supplyAsync(() -> {
					try {
						go.await();
					}
					catch (InterruptedException ex) {
						throw new IllegalStateException(ex);
					}
					return task.get();
				}, pool));
			}
			go.countDown();
			List<T> results = new ArrayList<>();
			for (CompletableFuture<T> future : running) {
				results.add(future.get(20, TimeUnit.SECONDS));
			}
			return results;
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void setsCountryCurrencyTimeZoneAndFlags() {
		try (App app = Support.app(new FakeApi()).start()) {
			Map<String, Object> body = app.get("91.0.0.1", "/").json();
			assertThat(body).containsEntry("ip", "91.0.0.1")
				.containsEntry("countryCode", "DE")
				.containsEntry("country", "Germany")
				.containsEntry("isEu", true)
				.containsEntry("currency", "EUR")
				.containsEntry("timezone", "Europe/Berlin")
				.containsEntry("isVpn", false)
				.containsEntry("isTor", false)
				.containsEntry("error", null);
			Map<?, ?> data = (Map<?, ?>) body.get("data");
			assertThat(((Map<?, ?>) data.get("geoLocation")).get("postal_Code")).isEqualTo("40211"); // the API's names
			assertThat(((Map<?, ?>) data.get("timezone")).containsKey("current_time")).isFalse();
			Map<String, Object> cached = app.client().lookup("91.0.0.1").data();
			assertThatThrownBy(() -> cached.put("x", "y")).isInstanceOf(UnsupportedOperationException.class);
			assertThatThrownBy(() -> ((Map<?, ?>) cached.get("geoLocation")).clear())
				.isInstanceOf(UnsupportedOperationException.class);
		}
	}

	@Test
	void anAddressWithNoKnownCountryGivesNullsNotInTheEu() {
		// The shape returned for 2606:4700:4700::1111 on 29 December 2026.
		IpwhoClient client = client(new FakeApi((uri, n) -> reply(200,
				"{\"success\":true,\"data\":{\"currency\":null,\"geoLocation\":{\"countryCode\":null,\"country\":null,\"is_in_eu\":true}}}")));
		IpwhoInfo info = client.lookup("2606:4700:4700::1111");
		assertThat(info.countryCode()).isNull();
		assertThat(info.isEu()).isNull();
		assertThat(info.currency()).isNull();
		assertThat(info.timezone()).isNull();
		assertThat(info.isVpn()).isNull();
		assertThat(info.error()).isNull();
	}

	@Test
	void sendsTheKeyInAHeaderOnly() {
		FakeApi api = new FakeApi();
		client(api).lookup("91.0.0.1");
		assertThat(api.calls).containsExactly(
				URI.create("https://api.ipwho.org/ip/91.0.0.1?get=geoLocation,timezone,currency,security"));
		assertThat(api.headers.get(0)).containsEntry("X-API-Key", "test-key")
			.containsEntry("User-Agent", "ipwho-spring-boot/" + IpwhoClient.VERSION);
	}

	/** The real transport, pointed at a server on this machine. */
	private static IpwhoTransport local(HttpServer server) {
		JdkIpwhoTransport real = new JdkIpwhoTransport();
		return (uri, headers, timeout) -> real.get(URI.create("http://127.0.0.1:" + server.getAddress().getPort()
				+ uri.getRawPath() + "?" + uri.getRawQuery()), headers, timeout);
	}

	private static HttpServer server() throws IOException {
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.setExecutor(Executors.newCachedThreadPool((task) -> {
			Thread thread = new Thread(task);
			thread.setDaemon(true);
			return thread;
		}));
		server.start();
		return server;
	}

	@Test
	void theRealTransportReadsAReplyAndSendsTheHeaders() throws IOException {
		HttpServer server = server();
		List<String> seen = new CopyOnWriteArrayList<>();
		server.createContext("/ip/", (exchange) -> {
			seen.add(exchange.getRequestURI().toString());
			seen.add(exchange.getRequestHeaders().getFirst("X-API-Key"));
			seen.add(exchange.getRequestHeaders().getFirst("User-Agent"));
			byte[] body = GERMANY.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		try {
			assertThat(client(local(server)).lookup("91.0.0.1").countryCode()).isEqualTo("DE");
			assertThat(seen).containsExactly("/ip/91.0.0.1?get=geoLocation,timezone,currency,security", "test-key",
					"ipwho-spring-boot/" + IpwhoClient.VERSION);
		}
		finally {
			server.stop(0);
		}
	}

	@Test
	void redirectsAreNotFollowed() throws IOException {
		HttpServer server = server();
		AtomicInteger elsewhere = new AtomicInteger();
		server.createContext("/ip/", (exchange) -> {
			exchange.getResponseHeaders().add("Location", "/elsewhere");
			exchange.sendResponseHeaders(302, -1);
			exchange.close();
		});
		server.createContext("/elsewhere", (exchange) -> {
			elsewhere.incrementAndGet();
			exchange.sendResponseHeaders(200, -1);
			exchange.close();
		});
		try {
			assertThat(client(local(server)).lookup("91.0.0.1").error()).isEqualTo("http_302");
			assertThat(elsewhere).hasValue(0);
		}
		finally {
			server.stop(0);
		}
		assertThatThrownBy(() -> new JdkIpwhoTransport(
				HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("Redirect.NEVER");
	}

	@Test
	void theTimeLimitCoversABodyThatStalls() throws IOException {
		HttpServer server = server();
		server.createContext("/ip/", (exchange) -> {
			exchange.sendResponseHeaders(200, 0);
			OutputStream body = exchange.getResponseBody();
			body.write('{');
			body.flush();
			sleep(5000);
			exchange.close();
		});
		try {
			IpwhoClient client = client(local(server), Duration.ofMillis(300), Duration.ofHours(1), 10);
			long started = System.nanoTime();
			assertThat(client.lookup("91.0.0.1").error()).isEqualTo("timeout");
			assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
		}
		finally {
			server.stop(0);
		}
	}

	@Test
	void theTimeLimitHoldsWhenTheTransportIgnoresIt() {
		IpwhoClient never = client((uri, headers, timeout) -> new CompletableFuture<>(), Duration.ofMillis(50),
				Duration.ofHours(1), 10);
		assertThat(never.lookup("91.0.0.1").error()).isEqualTo("timeout");

		IpwhoClient blocks = client((uri, headers, timeout) -> {
			sleep(5000);
			return reply(200, GERMANY);
		}, Duration.ofMillis(50), Duration.ofHours(1), 10);
		long started = System.nanoTime();
		assertThat(blocks.lookup("91.0.0.1").error()).isEqualTo("timeout");
		assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
		blocks.close();
	}

	@Test
	void atMostOneHundredCallsRunAtOnce() throws Exception {
		CountDownLatch release = new CountDownLatch(1);
		AtomicInteger entered = new AtomicInteger();
		AtomicInteger next = new AtomicInteger();
		IpwhoClient client = client((uri, headers, timeout) -> {
			entered.incrementAndGet();
			try {
				release.await();
			}
			catch (InterruptedException ex) {
				throw new IllegalStateException(ex);
			}
			return reply(200, GERMANY);
		}, Duration.ofMillis(200), Duration.ofHours(1), 1000);
		try {
			List<String> results = together(150, () -> client.lookup("91.0.1." + next.incrementAndGet()).error());
			assertThat(results).containsOnly("timeout");
			assertThat(entered.get()).isLessThanOrEqualTo(100);
		}
		finally {
			release.countDown();
			client.close();
		}
	}

	@Test
	void oneLookupForRepeatAndSimultaneousRequests() throws Exception {
		FakeApi api = new FakeApi((uri, n) -> later(200, 200, GERMANY));
		IpwhoClient client = client(api);
		assertThat(together(8, () -> client.lookup("91.0.0.1").countryCode())).containsOnly("DE");
		client.lookup("91.0.0.1");
		assertThat(api.calls).hasSize(1);
	}

	@Test
	void looksAnAddressUpAgainWhenTheCacheTimeIsOver() {
		FakeApi api = new FakeApi();
		IpwhoClient client = client(api, Duration.ofSeconds(1), Duration.ofMillis(1), 10);
		client.lookup("91.0.0.1");
		sleep(10);
		client.lookup("91.0.0.1");
		assertThat(api.calls).hasSize(2);
	}

	@Test
	void keepsAtMostMaxEntriesAddresses() {
		FakeApi api = new FakeApi();
		IpwhoClient client = client(api, Duration.ofSeconds(1), Duration.ofHours(1), 1);
		client.lookup("91.0.0.1");
		client.lookup("91.0.0.2");
		client.lookup("91.0.0.1");
		assertThat(api.calls).hasSize(3);
	}

	@Test
	void privateLocalAndReservedAddressesAreNotSent() {
		FakeApi api = new FakeApi();
		IpwhoClient client = client(api);
		for (String ip : new String[] { null, "", "10.0.0.1", "192.168.1.5", "172.31.0.1", "100.64.0.1", "127.0.0.1",
				"169.254.1.1", "192.0.0.1", "192.0.2.1", "198.18.0.1", "198.51.100.7", "203.0.113.9", "224.0.0.1",
				"255.255.255.255", "0.1.2.3", "::", "::1", "0:0:0:0:0:0:0:1", "fd00::1", "fc00::1", "fe80::1%eth0",
				"ff02::1", "64:ff9b::5b00:1", "2001:db8::1", "::ffff:127.0.0.1", "::ffff:a00:1", "garbage",
				"localhost", "example.com", "1.2.3", "1.2.3.4.5", "256.1.1.1", "091.0.0.1", ":::", "1::2::3",
				"91.0.0.1/24", "91.0.0.1?x=1", "2a02:8100::g" }) {
			IpwhoInfo info = client.lookup(ip);
			assertThat(info.error()).as(ip).isEqualTo("no_public_ip");
			assertThat(info.ip()).as(ip).isNull();
		}
		assertThat(api.calls).isEmpty();
	}

	@Test
	void cleansPortsAndReadsIpv4WrittenAsIpv6InAnySpelling() {
		FakeApi api = new FakeApi();
		IpwhoClient client = client(api);
		String[][] cases = { { "91.0.0.1:5555", "91.0.0.1" }, { "::ffff:91.0.0.2", "91.0.0.2" },
				{ "::ffff:5b00:3", "91.0.0.3" }, { "::FFFF:5B00:0004", "91.0.0.4" },
				{ "0:0:0:0:0:ffff:5b00:5", "91.0.0.5" }, { "0000:0000:0000:0000:0000:ffff:91.0.0.6", "91.0.0.6" },
				{ "[::ffff:91.0.0.7]:443", "91.0.0.7" }, { "[2a02:8100::1]:443", "2a02:8100::1" },
				{ "2a02:8101::1%eth0", "2a02:8101::1" } };
		for (String[] pair : cases) {
			assertThat(client.lookup(pair[0]).ip()).as(pair[0]).isEqualTo(pair[1]);
		}
		assertThat(api.calls).hasSize(cases.length); // one each: they are different visitors
	}

	@Test
	void ipv6AddressesInOneSlash64ShareALookupEachKeepingItsOwnIp() {
		FakeApi api = new FakeApi();
		IpwhoClient client = client(api);
		assertThat(client.lookup("2a02:8100:1:2::1").ip()).isEqualTo("2a02:8100:1:2::1");
		IpwhoInfo second = client.lookup("2a02:8100:0001:0002:ffff:ffff:ffff:ffff");
		assertThat(second.ip()).isEqualTo("2a02:8100:0001:0002:ffff:ffff:ffff:ffff");
		assertThat(second.countryCode()).isEqualTo("DE");
		assertThat(api.calls).hasSize(1);
		client.lookup("2a02:8100:1:3::1");
		client.lookup("2a02:8100::1");
		assertThat(api.calls).hasSize(3);
	}

	@Test
	void failuresSayWhy() {
		Object[][] cases = { { "not_found", 404, "{\"success\":false,\"message\":\"Reserved range/Invalid IP address\"}" },
				{ "invalid_api_key", 401, "{\"error\":\"invalid_api_key\"}" },
				{ "missing_entitlement", 403, "{\"error\":\"missing_entitlement\"}" },
				{ "rate_limit_exceeded", 429, "{\"error\":\"rate_limit_exceeded\"}" },
				{ "runtime_unavailable", 503, "{\"error\":\"runtime_unavailable\"}" },
				{ "http_500", 500, "{\"success\":false,\"message\":\"lookup error\"}" }, { "http_302", 302, "" },
				{ "http_404", 404, "<html>not found</html>" }, { "bad_response", 200, "<html>" },
				{ "bad_response", 200, "null" }, { "bad_response", 200, "{\"success\":true,\"data\":[]}" } };
		for (Object[] row : cases) {
			IpwhoInfo info = client(new FakeApi((uri, n) -> reply((int) row[1], (String) row[2]))).lookup("91.0.0.1");
			assertThat(info.error()).as((String) row[0]).isEqualTo(row[0]);
			assertThat(info.countryCode()).isNull();
			assertThat(info.data()).isNull();
			assertThat(info.ip()).isEqualTo("91.0.0.1");
		}
	}

	@Test
	void afterARefusalItStopsCallingForAWhile() {
		for (int status : new int[] { 401, 403, 429 }) {
			FakeApi api = new FakeApi((uri, n) -> reply(status, "{\"error\":\"rate_limit_exceeded\"}"));
			IpwhoClient client = client(api);
			client.lookup("91.0.0.1");
			assertThat(client.lookup("91.0.0.2").error()).isEqualTo("rate_limit_exceeded");
			assertThat(api.calls).hasSize(1);
		}
	}

	@Test
	void afterABurstLimitItCallsAgainAboutASecondLater() {
		IpwhoClient client = client(new FakeApi(
				(uri, n) -> (n == 1) ? reply(429, "{\"error\":\"burst_limit_exceeded\"}") : reply(200, GERMANY)));
		client.lookup("91.0.0.1");
		sleep(1100);
		assertThat(client.lookup("91.0.0.1").countryCode()).isEqualTo("DE");
	}

	@Test
	void aLateBurstRefusalDoesNotCutALongerPauseShort() throws Exception {
		CountDownLatch both = new CountDownLatch(2);
		CompletableFuture<IpwhoTransport.Response> burst = new CompletableFuture<>();
		CompletableFuture<IpwhoTransport.Response> daily = new CompletableFuture<>();
		FakeApi api = new FakeApi((uri, n) -> {
			both.countDown();
			return uri.getPath().endsWith("91.0.0.2") ? burst : daily;
		});
		IpwhoClient client = client(api, Duration.ofSeconds(10), Duration.ofHours(1), 10);
		CompletableFuture<IpwhoInfo> first = CompletableFuture.supplyAsync(() -> client.lookup("91.0.0.1"));
		CompletableFuture<IpwhoInfo> second = CompletableFuture.supplyAsync(() -> client.lookup("91.0.0.2"));
		assertThat(both.await(5, TimeUnit.SECONDS)).isTrue();
		daily.complete(new IpwhoTransport.Response(429, "{\"error\":\"rate_limit_exceeded\"}"));
		first.get(5, TimeUnit.SECONDS);
		burst.complete(new IpwhoTransport.Response(429, "{\"error\":\"burst_limit_exceeded\"}"));
		second.get(5, TimeUnit.SECONDS);
		sleep(1100);
		assertThat(client.lookup("91.0.0.3").error()).isEqualTo("rate_limit_exceeded");
		assertThat(api.calls).hasSize(2);
	}

	@Test
	void aKnownCountryIsKeptWhenALaterLookupFailsOrIsRefused() {
		for (int status : new int[] { 500, 429 }) {
			IpwhoClient client = client(new FakeApi((uri, n) -> (n == 1) ? reply(200, GERMANY)
					: reply(status, "{\"error\":\"rate_limit_exceeded\"}")), Duration.ofSeconds(1), Duration.ofMillis(1),
					10);
			for (int i = 0; i < 3; i++) {
				assertThat(client.lookup("91.0.0.1").countryCode()).as("%d, call %d", status, i).isEqualTo("DE");
				sleep(10);
			}
		}
	}

	@Test
	void errorsReportedNeverContainTheKey() {
		IpwhoTransport throwsAtOnce = (uri, headers, timeout) -> {
			throw new IllegalArgumentException("bad header: " + headers);
		};
		IpwhoTransport failsLater = (uri, headers, timeout) -> CompletableFuture
			.failedFuture(new IOException("bad header: " + headers));
		for (IpwhoTransport api : List.of(throwsAtOnce, failsLater)) {
			this.errors.clear();
			new IpwhoClient("secret-key-123", Duration.ofSeconds(1), Duration.ofHours(1), 10, api, this.errors::add)
				.lookup("91.0.0.1");
			assertThat(this.errors).hasSize(1);
			assertThat(this.errors.get(0).code()).isEqualTo("network_error");
			assertThat(this.errors.get(0).toString()).doesNotContain("secret-key-123");
		}
	}

	@Test
	void anErrorHandlerThatFailsDoesNotFailTheLookup() {
		IpwhoErrorHandler broken = (error) -> {
			throw new IllegalStateException("logger down");
		};
		IpwhoErrorHandler worse = (error) -> {
			throw new AssertionError("logger down");
		};
		IpwhoErrorHandler async = (error) -> CompletableFuture.runAsync(() -> {
			throw new IllegalStateException("logger down");
		});
		for (IpwhoErrorHandler handler : List.of(broken, worse, async)) {
			try (App app = Support.app(new FakeApi((uri, n) -> reply(500, "{}")))
				.bean(IpwhoErrorHandler.class, handler)
				.start()) {
				Support.Reply response = app.get("91.0.0.1", "/");
				assertThat(response.status()).isEqualTo(200);
				assertThat(response.json()).containsEntry("error", "http_500");
			}
		}
	}

}
