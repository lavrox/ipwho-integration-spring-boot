package com.lavrox.ipwho;

import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;

import org.springframework.boot.Banner;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.json.JsonMapper;

/** A real Spring Boot app on Tomcat, with a stand-in for the API. No key, no network. */
final class Support {

	static final String SECRET = "SECRET";

	/** A reply captured from GET /ip/91.0.0.1?get=geoLocation,timezone,currency,security */
	static final String GERMANY = resource("/reply-91.0.0.1.json");

	private Support() {
	}

	private static String resource(String name) {
		try (InputStream in = Support.class.getResourceAsStream(name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}

	static CompletableFuture<IpwhoTransport.Response> reply(int status, String body) {
		return CompletableFuture.completedFuture(new IpwhoTransport.Response(status, body));
	}

	static CompletableFuture<IpwhoTransport.Response> later(long millis, int status, String body) {
		return CompletableFuture.supplyAsync(() -> new IpwhoTransport.Response(status, body),
				CompletableFuture.delayedExecutor(millis, TimeUnit.MILLISECONDS));
	}

	static final class FakeApi implements IpwhoTransport {

		final List<URI> calls = new CopyOnWriteArrayList<>();

		final List<Map<String, String>> headers = new CopyOnWriteArrayList<>();

		private final BiFunction<URI, Integer, CompletableFuture<Response>> replies;

		FakeApi() {
			this((uri, n) -> reply(200, GERMANY));
		}

		FakeApi(BiFunction<URI, Integer, CompletableFuture<Response>> replies) {
			this.replies = replies;
		}

		@Override
		public synchronized CompletableFuture<Response> get(URI uri, Map<String, String> sent, Duration timeout) {
			this.calls.add(uri);
			this.headers.add(sent);
			return this.replies.apply(uri, this.calls.size());
		}

	}

	@SpringBootConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration
	@Import({ Routes.class, Members.class, PathRules.class })
	static class TestApp {

	}

	@RestController
	static class Routes {

		@GetMapping("/")
		IpwhoInfo home(IpwhoInfo info) {
			return info;
		}

		@GetMapping("/health")
		IpwhoInfo health(IpwhoInfo info) {
			return info;
		}

		@BlockCountries("de")
		@GetMapping("/blocked")
		String blocked() {
			return SECRET;
		}

		@BlockCountries(value = "DE", status = 451)
		@GetMapping("/legal")
		String legal() {
			return SECRET;
		}

		@BlockCountries("FR")
		@GetMapping("/other")
		String other() {
			return SECRET;
		}

		@AllowCountries({ "DE", "FR" })
		@GetMapping("/eu")
		String eu() {
			return SECRET;
		}

		@AllowCountries("AU")
		@GetMapping("/au")
		String au() {
			return SECRET;
		}

		@AllowCountries("AU")
		@BlockCountries("DE")
		@GetMapping("/lenient")
		String lenient() {
			return SECRET;
		}

		@BlockCountries(value = "DE", blockUnknown = true)
		@GetMapping("/strict")
		String strict() {
			return SECRET;
		}

		@GetMapping("/shop")
		String shop() {
			return SECRET;
		}

		@GetMapping("/shop/{item}")
		String item(@PathVariable("item") String item) {
			return SECRET;
		}

	}

	@RestController
	@BlockCountries("DE")
	@RequestMapping("/members")
	static class Members {

		@GetMapping
		String list() {
			return SECRET;
		}

		@GetMapping("/{id}")
		String one(@PathVariable("id") String id) {
			return SECRET;
		}

	}

	static class PathRules implements WebMvcConfigurer {

		@Override
		public void addInterceptors(InterceptorRegistry registry) {
			registry.addInterceptor(CountryRule.block("DE")).addPathPatterns("/shop/**", "/docs/**");
		}

	}

	record Reply(int status, Map<String, String> headers, String body) {

		@SuppressWarnings("unchecked")
		Map<String, Object> json() {
			return JsonMapper.builder().build().readValue(this.body, Map.class);
		}

	}

	static Builder app(IpwhoTransport api) {
		return new Builder(api);
	}

	static final class Builder {

		private final IpwhoTransport api;

		private final Map<String, String> properties = new LinkedHashMap<>();

		private final List<Class<?>> sources = new ArrayList<>(List.of(TestApp.class));

		private final List<Runner> beans = new ArrayList<>();

		private Builder(IpwhoTransport api) {
			this.api = api;
			set("server.port", "0");
			set("server.address", "127.0.0.1");
			set("server.forward-headers-strategy", "native");
			set("ipwho.api-key", "test-key");
			set("logging.level.root", "warn");
		}

		/** A null value leaves the property out. */
		Builder set(String name, String value) {
			if (value == null) {
				this.properties.remove(name);
			}
			else {
				this.properties.put(name, value);
			}
			return this;
		}

		/** Another application class in place of the usual one and its routes. */
		Builder main(Class<?> main) {
			this.sources.set(0, main);
			return this;
		}

		Builder with(Class<?> source) {
			this.sources.add(source);
			return this;
		}

		<T> Builder bean(Class<T> type, T bean) {
			this.beans.add((context) -> context.registerBean(type, () -> bean));
			return this;
		}

		App start() {
			ConfigurableApplicationContext context = new SpringApplicationBuilder(
					this.sources.toArray(Class<?>[]::new))
				.web(WebApplicationType.SERVLET)
				.bannerMode(Banner.Mode.OFF)
				.initializers((initialized) -> {
					GenericApplicationContext generic = (GenericApplicationContext) initialized;
					generic.registerBean(IpwhoTransport.class, () -> this.api);
					this.beans.forEach((bean) -> bean.register(generic));
				})
				.run(this.properties.entrySet()
					.stream()
					.map((property) -> "--" + property.getKey() + "=" + property.getValue())
					.toArray(String[]::new));
			return new App(context, context.getEnvironment().getRequiredProperty("local.server.port", Integer.class));
		}

	}

	interface Runner {

		void register(GenericApplicationContext context);

	}

	record App(ConfigurableApplicationContext context, int port) implements AutoCloseable {

		/** A request from the given visitor, through a proxy on this machine. */
		Reply get(String visitor, String path) {
			return (visitor != null) ? send(path, "X-Forwarded-For: " + visitor) : send(path);
		}

		/** The path goes on the wire exactly as written. */
		Reply send(String path, String... headerLines) {
			try (Socket socket = new Socket("127.0.0.1", this.port)) {
				socket.setSoTimeout(10_000);
				StringBuilder request = new StringBuilder("GET " + path + " HTTP/1.0\r\nHost: localhost\r\n");
				for (String line : headerLines) {
					request.append(line).append("\r\n");
				}
				request.append("\r\n");
				socket.getOutputStream().write(request.toString().getBytes(StandardCharsets.UTF_8));
				String raw = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
				int split = raw.indexOf("\r\n\r\n");
				String[] head = raw.substring(0, split).split("\r\n");
				Map<String, String> headers = new LinkedHashMap<>();
				for (int i = 1; i < head.length; i++) {
					int colon = head[i].indexOf(':');
					headers.put(head[i].substring(0, colon).toLowerCase(Locale.ROOT),
							head[i].substring(colon + 1).trim());
				}
				return new Reply(Integer.parseInt(head[0].split(" ")[1]), headers, raw.substring(split + 4));
			}
			catch (IOException ex) {
				throw new IllegalStateException(ex);
			}
		}

		IpwhoClient client() {
			return this.context.getBean(IpwhoClient.class);
		}

		@Override
		public void close() {
			this.context.close();
		}

	}

}
