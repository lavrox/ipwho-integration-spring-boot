package com.lavrox.ipwho;

import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Looks up addresses on the IPWho.org IP geolocation API and keeps the answers.
 * It is safe to use from many threads, and a lookup never throws.
 */
public final class IpwhoClient implements AutoCloseable {

	/** The version of this package, sent in the User-Agent header. */
	public static final String VERSION = "0.1.0";

	private static final String API_URL = "https://api.ipwho.org/ip/";

	private static final String FIELDS = "geoLocation,timezone,currency,security";

	/** The most calls running at once, so a transport or name server that hangs can't pile them up. */
	private static final int MAX_IN_FLIGHT = 100;

	private static final long MINUTE = TimeUnit.MINUTES.toNanos(1);

	private static final long SECOND = TimeUnit.SECONDS.toNanos(1);

	private static final Logger logger = LoggerFactory.getLogger(IpwhoClient.class);

	private final Map<String, String> headers;

	private final Duration timeout;

	private final long ttl;

	private final int maxEntries;

	private final IpwhoTransport transport;

	private final IpwhoErrorHandler errorHandler;

	private final JsonMapper json = JsonMapper.builder().build();

	private final Semaphore slots = new Semaphore(MAX_IN_FLIGHT);

	private final ExecutorService executor = Executors.newCachedThreadPool((task) -> {
		Thread thread = new Thread(task, "ipwho-lookup");
		thread.setDaemon(true);
		return thread;
	});

	private final AtomicBoolean warnedNoPublicIp = new AtomicBoolean();

	// Guards the cache and the pause.
	private final Object lock = new Object();

	private final LinkedHashMap<String, Entry> cache = new LinkedHashMap<>();

	private long pausedUntil;

	private String pausedCode; // null until the API has refused a call

	/**
	 * Creates a client. In a Spring Boot app the starter creates it from your properties.
	 * @param apiKey your API key
	 * @param timeout the longest a lookup takes
	 * @param cacheTtl how long an answer is kept
	 * @param maxEntries the most addresses kept in memory
	 * @param transport what makes the HTTP call
	 * @param errorHandler receives failed lookups, or null to log them
	 */
	public IpwhoClient(String apiKey, Duration timeout, Duration cacheTtl, int maxEntries, IpwhoTransport transport,
			IpwhoErrorHandler errorHandler) {
		String key = (apiKey != null) ? apiKey.trim() : "";
		if (key.isEmpty()) {
			throw new IllegalArgumentException(
					"ipwho: set IPWHO_API_KEY or ipwho.api-key. Free key: https://www.ipwho.org/free-plan");
		}
		// The JDK quotes a header it rejects in its exception, so check here and don't quote it.
		if (!key.chars().allMatch((c) -> c > ' ' && c < 0x7f)) {
			throw new IllegalArgumentException(
					"ipwho: the API key has a space, a line break or another character that can't be sent");
		}
		require(timeout, "ipwho.timeout", Duration.ofMillis(1), Duration.ofHours(1));
		require(cacheTtl, "ipwho.cache-ttl", Duration.ZERO, Duration.ofDays(3650));
		if (maxEntries < 1) {
			throw new IllegalArgumentException("ipwho: ipwho.max-entries must be at least 1");
		}
		this.headers = Map.of("X-API-Key", key, "User-Agent", "ipwho-spring-boot/" + VERSION);
		this.timeout = timeout;
		this.ttl = cacheTtl.toNanos();
		this.maxEntries = maxEntries;
		this.transport = transport;
		this.errorHandler = (errorHandler != null) ? errorHandler : (error) -> logger.warn(error.message());
	}

	private static void require(Duration value, String name, Duration least, Duration most) {
		if (value == null || value.compareTo(least) < 0 || value.compareTo(most) > 0) {
			throw new IllegalArgumentException(
					"ipwho: " + name + " must be from " + least.toMillis() + " ms to " + most.toHours() + " hours");
		}
	}

	/**
	 * Returns what is known about one address, from the cache or from the API. A port,
	 * brackets or a zone ID are removed first. Private and reserved addresses are not sent.
	 * @param address an IP address
	 * @return the answer; its error says why when there is none
	 */
	public IpwhoInfo lookup(String address) {
		IpAddresses.Address ip = IpAddresses.publicAddress(address);
		if (ip == null) {
			return IpwhoInfo.unanswered(null, "no_public_ip");
		}
		// Addresses in one IPv6 block share an answer, so put this one on it.
		return find(ip).withIp(ip.text());
	}

	private IpwhoInfo find(IpAddresses.Address ip) {
		Entry entry;
		CompletableFuture<IpwhoInfo> pending;
		boolean owner = false;
		synchronized (this.lock) {
			long now = System.nanoTime();
			entry = this.cache.get(ip.cacheKey());
			if (entry != null && entry.pending != null) {
				// Requests that arrive together share one lookup.
				pending = entry.pending;
			}
			else if (entry != null && entry.expiresAt - now > 0) {
				return entry.result;
			}
			else if (this.pausedCode != null && this.pausedUntil - now > 0) {
				// The last real answer is used when a new lookup can't be made.
				return (entry != null && entry.known != null) ? entry.known
						: IpwhoInfo.unanswered(null, this.pausedCode);
			}
			else {
				if (entry == null) {
					entry = new Entry();
				}
				else {
					this.cache.remove(ip.cacheKey());
				}
				this.cache.put(ip.cacheKey(), entry);
				if (this.cache.size() > this.maxEntries) {
					this.cache.remove(this.cache.keySet().iterator().next());
				}
				pending = new CompletableFuture<>();
				entry.pending = pending;
				owner = true;
			}
		}
		if (owner) {
			refresh(entry, pending, ip.text());
		}
		return pending.join();
	}

	private void refresh(Entry entry, CompletableFuture<IpwhoInfo> pending, String ip) {
		Outcome outcome = new Outcome(IpwhoInfo.unanswered(null, "network_error"), MINUTE, false, null);
		try {
			outcome = fetch(ip);
		}
		finally {
			IpwhoInfo result;
			synchronized (this.lock) {
				if (outcome.answered()) {
					entry.known = outcome.result();
				}
				// A failure doesn't turn a known country into an unknown one.
				result = (entry.known != null) ? entry.known : outcome.result();
				entry.result = result;
				entry.expiresAt = System.nanoTime() + outcome.ttl(); // 0 means "ask again next time"
				entry.pending = null;
			}
			pending.complete(result);
		}
		if (outcome.failure() != null) {
			report(outcome.failure());
		}
	}

	/** Calls the user's error handler. One that throws must not take the request with it. */
	void report(IpwhoError error) {
		try {
			this.errorHandler.onError(error);
		}
		catch (Throwable ex) {
			logger.debug("ipwho: the error handler failed");
		}
	}

	boolean firstNoPublicIpWarning() {
		return this.warnedNoPublicIp.compareAndSet(false, true);
	}

	private Outcome fetch(String ip) {
		IpwhoTransport.Response response = null;
		String failure = null;
		long ttlAfterFailure = MINUTE;
		try {
			response = call(URI.create(API_URL + ip + "?get=" + FIELDS));
		}
		// The exceptions are not passed on: they could carry request details.
		catch (NoSlotException ex) {
			failure = "timeout";
			ttlAfterFailure = 0;
		}
		catch (TimeoutException ex) {
			failure = "timeout";
		}
		catch (ExecutionException ex) {
			failure = (ex.getCause() instanceof HttpTimeoutException) ? "timeout" : "network_error";
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			failure = "network_error";
			ttlAfterFailure = 0;
		}
		catch (RuntimeException ex) {
			failure = "network_error";
		}
		if (failure != null || response == null) {
			return failed((failure != null) ? failure : "network_error", ttlAfterFailure, 0);
		}
		return read(response);
	}

	private Outcome read(IpwhoTransport.Response response) {
		int status = response.status();
		Map<?, ?> body = parse(response.body());
		if (status == 200 && Boolean.TRUE.equals(body.get("success")) && body.get("data") instanceof Map<?, ?> data) {
			return new Outcome(IpwhoInfo.answered(data), this.ttl, true, null);
		}
		// Only the API's own "no such address" reply counts. Any other 404 (a proxy
		// or routing fault) is a failure that is tried again.
		if (status == 404 && Boolean.FALSE.equals(body.get("success"))) {
			return new Outcome(IpwhoInfo.unanswered(null, "not_found"), this.ttl, true, null);
		}
		String code = (body.get("error") instanceof String error && !error.isEmpty()) ? error
				: (status == 200) ? "bad_response" : "http_" + status;
		if (status == 401 || status == 403 || status == 429) {
			pause(code);
			return failed(code, 0, status);
		}
		return failed(code, MINUTE, status);
	}

	private Map<?, ?> parse(String body) {
		try {
			return (body != null && this.json.readValue(body, Object.class) instanceof Map<?, ?> map) ? map : Map.of();
		}
		catch (RuntimeException ex) {
			return Map.of();
		}
	}

	private void pause(String code) {
		long wait = code.equals("burst_limit_exceeded") ? SECOND : MINUTE;
		synchronized (this.lock) {
			long until = System.nanoTime() + wait;
			// A short pause arriving late must not cut a longer one.
			if (this.pausedCode == null || until - this.pausedUntil > 0) {
				this.pausedUntil = until;
				this.pausedCode = code;
			}
		}
	}

	private static Outcome failed(String code, long ttl, int status) {
		String message = "ipwho: lookup failed (" + code + ((status != 0) ? ", HTTP " + status : "") + ")";
		return new Outcome(IpwhoInfo.unanswered(null, code), ttl, false, new IpwhoError(code, status, message));
	}

	/**
	 * One call with a time limit that holds for connecting, name lookup and the body,
	 * even if the transport blocks or ignores the limit it is given.
	 */
	private IpwhoTransport.Response call(URI uri)
			throws NoSlotException, InterruptedException, ExecutionException, TimeoutException {
		long deadline = System.nanoTime() + this.timeout.toNanos();
		if (!this.slots.tryAcquire(this.timeout.toNanos(), TimeUnit.NANOSECONDS)) {
			throw new NoSlotException();
		}
		CompletableFuture<IpwhoTransport.Response> result = new CompletableFuture<>();
		AtomicReference<CompletableFuture<IpwhoTransport.Response>> running = new AtomicReference<>();
		boolean started = false;
		try {
			this.executor.execute(() -> start(uri, result, running));
			started = true;
		}
		finally {
			if (!started) {
				this.slots.release();
			}
		}
		try {
			return result.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
		}
		finally {
			if (!result.isDone()) {
				result.cancel(false);
				CompletableFuture<IpwhoTransport.Response> call = running.get();
				if (call != null) {
					call.cancel(true);
				}
			}
		}
	}

	/** Runs on a lookup thread. The slot is held until the call itself is over. */
	private void start(URI uri, CompletableFuture<IpwhoTransport.Response> result,
			AtomicReference<CompletableFuture<IpwhoTransport.Response>> running) {
		boolean watching = false;
		try {
			CompletableFuture<IpwhoTransport.Response> call = this.transport.get(uri, this.headers, this.timeout);
			call.whenComplete((response, failure) -> {
				this.slots.release();
				if (failure != null) {
					Throwable cause = (failure.getCause() != null) ? failure.getCause() : failure;
					result.completeExceptionally(cause);
				}
				else {
					result.complete(response);
				}
			});
			watching = true;
			running.set(call);
			if (result.isDone()) {
				call.cancel(true);
			}
		}
		catch (Throwable ex) {
			result.completeExceptionally(ex);
		}
		finally {
			if (!watching) {
				this.slots.release();
			}
		}
	}

	/** Stops the lookup threads. */
	@Override
	public void close() {
		this.executor.shutdownNow();
	}

	private static final class Entry {

		IpwhoInfo result;

		IpwhoInfo known; // the last real answer

		long expiresAt;

		CompletableFuture<IpwhoInfo> pending; // set while a lookup is running

	}

	private record Outcome(IpwhoInfo result, long ttl, boolean answered, IpwhoError failure) {
	}

	private static final class NoSlotException extends Exception {

		private static final long serialVersionUID = 1L;

	}

}
