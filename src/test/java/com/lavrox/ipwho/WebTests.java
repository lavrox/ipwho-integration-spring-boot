package com.lavrox.ipwho;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.SpringBootVersion;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.server.RequestPath;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurationSupport;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import com.lavrox.ipwho.Support.App;
import com.lavrox.ipwho.Support.FakeApi;
import com.lavrox.ipwho.Support.Reply;

import static com.lavrox.ipwho.Support.SECRET;
import static com.lavrox.ipwho.Support.reply;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The filter, the country rules and the trusted-proxy settings, in a running app. */
class WebTests {

	private static final String GERMAN = "91.0.0.1";

	private static FakeApi australia() {
		return new FakeApi((uri, n) -> reply(200,
				"{\"success\":true,\"data\":{\"geoLocation\":{\"countryCode\":\"AU\",\"country\":\"Australia\",\"is_in_eu\":false}}}"));
	}

	// --- where the visitor's address comes from ---

	@Test
	void aVisitorCannotPickTheirAddressPastTheTrustedProxy() {
		try (App app = Support.app(new FakeApi()).start()) {
			assertThat(app.get("8.8.4.4, 91.0.0.1", "/").json()).containsEntry("ip", "91.0.0.1");
			assertThat(app.send("/", "X-Forwarded-For: 8.8.4.4", "X-Forwarded-For: 91.0.0.2").json())
				.containsEntry("ip", "91.0.0.2");
		}
	}

	@Test
	void forwardedHeadersAreIgnoredByDefaultAndWarnedAboutOnce() {
		FakeApi api = new FakeApi();
		List<IpwhoError> errors = new CopyOnWriteArrayList<>();
		try (App app = Support.app(api)
			.set("server.forward-headers-strategy", null)
			.bean(IpwhoErrorHandler.class, errors::add)
			.start()) {
			assertThat(app.get(null, "/").json()).containsEntry("error", "no_public_ip");
			assertThat(errors).isEmpty(); // local development: nothing forwarded, nothing to say
			assertThat(app.get(GERMAN, "/").json()).containsEntry("error", "no_public_ip").containsEntry("ip", null);
			app.get(GERMAN, "/");
			assertThat(api.calls).isEmpty();
			assertThat(errors).extracting(IpwhoError::message)
				.singleElement()
				.asString()
				.contains("forwarded headers");
		}
	}

	@Test
	void aPeerThatIsNotATrustedProxyIsNotBelieved() {
		FakeApi api = new FakeApi();
		try (App app = Support.app(api).set("server.tomcat.remoteip.internal-proxies", "10.0.0.0/8").start()) {
			assertThat(app.get(GERMAN, "/").json()).containsEntry("error", "no_public_ip");
			assertThat(api.calls).isEmpty();
		}
	}

	/** What the README warns about. */
	@Test
	void theFrameworkStrategyTakesTheLeftMostAddressFromAnyone() {
		try (App app = Support.app(new FakeApi()).set("server.forward-headers-strategy", "framework").start()) {
			assertThat(app.get("8.8.4.4, 91.0.0.1", "/").json()).containsEntry("ip", "8.8.4.4");
		}
	}

	@Test
	void theSpringBoot42PropertyNameWorksToo() {
		assumeTrue(!SpringBootVersion.getVersion().startsWith("4.1."));
		try (App app = Support.app(new FakeApi())
			.set("server.forward-headers-strategy", null)
			.set("server.request.header.forwarded.strategy", "web-server")
			.start()) {
			assertThat(app.get(GERMAN, "/").json()).containsEntry("ip", GERMAN);
		}
	}

	@Test
	void yourOwnResolverAndSkip() {
		// The skip from the README: matched on the path Spring routes on.
		PathPattern health = PathPatternParser.defaultInstance.parse("/health");
		IpwhoSkip skip = (request) -> health.matches(
				RequestPath.parse(request.getRequestURI(), request.getContextPath()).pathWithinApplication());
		FakeApi api = new FakeApi();
		try (App app = Support.app(api)
			.set("server.servlet.context-path", "/base")
			.bean(IpwhoClientIpResolver.class, (request) -> "91.0.0.9")
			.bean(IpwhoSkip.class, skip)
			.start()) {
			assertThat(app.get(null, "/base/health").json()).containsEntry("error", "skipped");
			assertThat(api.calls).isEmpty();
			assertThat(app.get(null, "/base/").json()).containsEntry("ip", "91.0.0.9");
		}
	}

	// --- country rules ---

	private static void assertRefused(Reply response, int status) {
		assertThat(response.status()).isEqualTo(status);
		assertThat(response.body()).doesNotContain(SECRET);
		assertThat(response.headers()).containsEntry("cache-control", "private, no-store");
	}

	@Test
	void annotationsRefuseAndLetThrough() {
		try (App app = Support.app(new FakeApi()).start()) {
			assertRefused(app.get(GERMAN, "/blocked"), 403);
			assertThat(app.get(GERMAN, "/blocked").body()).isEqualTo("Sorry, this is not available in your country.");
			assertRefused(app.get(GERMAN, "/legal"), 451);
			assertThat(app.get(GERMAN, "/other").body()).contains(SECRET);
			assertThat(app.get(GERMAN, "/eu").body()).contains(SECRET);
			assertRefused(app.get(GERMAN, "/au"), 403);
			assertRefused(app.get(GERMAN, "/lenient"), 403);
			assertRefused(app.get(GERMAN, "/members"), 403);
			assertRefused(app.get(GERMAN, "/members/7"), 403);
			assertRefused(app.send("/blocked", "X-Forwarded-For: " + GERMAN), 403);
		}
	}

	@Test
	void anUnknownCountryIsLetThroughUnlessBlockUnknown() {
		try (App app = Support.app(new FakeApi((uri, n) -> reply(500, "{}"))).start()) {
			assertThat(app.get(GERMAN, "/lenient").body()).contains(SECRET);
			assertThat(app.get(GERMAN, "/members").body()).contains(SECRET);
			assertRefused(app.get(GERMAN, "/strict"), 403);
		}
	}

	@Test
	void aKnownCountryKeepsBeingRefusedWhenTheApiFails() {
		FakeApi api = new FakeApi(
				(uri, n) -> (n == 1) ? reply(200, Support.GERMANY) : reply(429, "{\"error\":\"rate_limit_exceeded\"}"));
		try (App app = Support.app(api).set("ipwho.cache-ttl", "1ms").start()) {
			for (int i = 0; i < 3; i++) {
				assertRefused(app.get(GERMAN, "/blocked"), 403);
			}
		}
	}

	@Test
	void applicationWideRulesCoverEveryRequest() {
		try (App app = Support.app(new FakeApi())
			.set("ipwho.block-countries", "de")
			.set("ipwho.refusal-status", "451")
			.start()) {
			for (String path : new String[] { "/", "/health", "/nothing-here", "/docs/price.txt", "//docs/price.txt",
					"/error" }) {
				assertRefused(app.get(GERMAN, path), 451);
			}
			assertThat(app.get(null, "/docs/price.txt").body()).contains(SECRET);
		}
		try (App app = Support.app(new FakeApi()).set("ipwho.allow-countries", "AU,NZ").start()) {
			assertRefused(app.get(GERMAN, "/"), 403);
			assertThat(app.get(null, "/").status()).isEqualTo(200); // unknown is let through
		}
		try (App app = Support.app(new FakeApi())
			.set("ipwho.block-countries", "")
			.set("ipwho.block-unknown", "true")
			.start()) {
			assertThat(app.get(GERMAN, "/").status()).isEqualTo(200);
			assertRefused(app.get(null, "/"), 403);
		}
	}

	@Configuration(proxyBeanMethods = false)
	static class EarlierLayer {

		/** Answers /login itself, at the order Spring Security's filters use. */
		@Bean
		FilterRegistrationBean<Filter> login() {
			Filter filter = (request, response, chain) -> {
				if (((jakarta.servlet.http.HttpServletRequest) request).getRequestURI().equals("/login")) {
					response.getWriter().write(SECRET);
				}
				else {
					chain.doFilter(request, response);
				}
			};
			FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>(filter);
			registration.setOrder(-100);
			return registration;
		}

	}

	@Test
	void applicationWideRulesRunBeforeFiltersThatAnswerByThemselves() {
		try (App app = Support.app(new FakeApi()).with(EarlierLayer.class).set("ipwho.block-countries", "DE").start()) {
			assertRefused(app.get(GERMAN, "/login"), 403);
		}
		// Per-route rules never see such a request, as the README says.
		try (App app = Support.app(new FakeApi()).with(EarlierLayer.class).start()) {
			assertThat(app.get(GERMAN, "/login").body()).contains(SECRET);
		}
	}

	private static final String[] SPELLINGS = { "/shop", "/shop/", "/shop//", "//shop", "///shop", "/shop;x=1",
			"/shop;jsessionid=A1", "/;x/shop", "/%73hop", "/sh%6Fp", "/SHOP", "/shop.json", "/./shop", "/x/../shop",
			"/shop%2F", "/shop%3B", "/shop?x=1", "/shop/shoes", "/shop;a/shoes", "/shop/%73hoes", "/shop//shoes",
			"/members", "/members/7", "/members;a=b/7", "/%6Dembers", "//members", "/x/../members/7", "/members/./7",
			"/blocked", "/blocked;a=1", "/%62locked", "//blocked", "/blocked/" };

	@Test
	void rulesHoldForEverySpellingThatReachesTheHandler() {
		for (String base : new String[] { "", "/base" }) {
			List<String> leaked = new ArrayList<>();
			try (App app = Support.app(new FakeApi()).set("server.servlet.context-path", base).start()) {
				for (String path : SPELLINGS) {
					if (app.get(GERMAN, base + path).body().contains(SECRET)) {
						leaked.add(base + path);
					}
				}
			}
			assertThat(leaked).isEmpty();
			// The same spellings do reach the handlers for a visitor who is let through.
			try (App app = Support.app(australia()).set("server.servlet.context-path", base).start()) {
				for (String path : new String[] { "/shop", "/shop;x=1", "/%73hop", "/shop/%73hoes", "/members;a=b/7",
						"/%62locked" }) {
					assertThat(app.get(GERMAN, base + path).body()).as(base + path).contains(SECRET);
				}
			}
		}
	}

	@Test
	void aPathRuleCoversAStaticFileAtItsUsualSpellings() {
		try (App app = Support.app(new FakeApi()).start()) {
			for (String path : new String[] { "/docs/price.txt", "/docs/%70rice.txt", "/docs;a=1/price.txt",
					"/%64ocs/price.txt" }) {
				assertRefused(app.get(GERMAN, path), 403);
			}
		}
	}

	/**
	 * What the README warns about: Spring's static file handler tidies a path that the rule's
	 * pattern was matched against as written.
	 */
	@Test
	void aPathRuleDoesNotCoverEverySpellingOfAStaticFile() {
		try (App app = Support.app(new FakeApi()).start()) {
			assertThat(app.get(GERMAN, "//docs/price.txt").body()).contains(SECRET);
		}
	}

	@Test
	void yourOwnRefusal() {
		IpwhoRefusalHandler redirect = (request, response, info) -> response.sendRedirect("/sorry?" + info.countryCode());
		try (App app = Support.app(new FakeApi()).bean(IpwhoRefusalHandler.class, redirect).start()) {
			for (String path : new String[] { "/blocked", "/shop", "/members" }) {
				Reply response = app.get(GERMAN, path);
				assertThat(response.status()).as(path).isEqualTo(302);
				assertThat(response.headers().get("location")).endsWith("/sorry?DE");
				assertThat(response.body()).doesNotContain(SECRET);
			}
		}
	}

	@Test
	void aRefusalHandlerThatSendsNothingOrFailsStillRefuses() {
		IpwhoRefusalHandler nothing = (request, response, info) -> {
		};
		IpwhoRefusalHandler fails = (request, response, info) -> {
			throw new IllegalStateException("view missing");
		};
		for (boolean appWide : new boolean[] { false, true }) {
			Support.Builder builder = Support.app(new FakeApi()).bean(IpwhoRefusalHandler.class, nothing);
			try (App app = builder.set("ipwho.block-countries", appWide ? "DE" : null).start()) {
				for (String path : new String[] { "/blocked", "/shop" }) {
					assertRefused(app.get(GERMAN, path), HttpServletResponse.SC_FORBIDDEN);
				}
			}
			builder = Support.app(new FakeApi()).bean(IpwhoRefusalHandler.class, fails);
			try (App app = builder.set("ipwho.block-countries", appWide ? "DE" : null).start()) {
				for (String path : new String[] { "/blocked", "/shop" }) {
					Reply response = app.get(GERMAN, path);
					assertThat(response.status()).isEqualTo(500);
					assertThat(response.body()).doesNotContain(SECRET);
				}
			}
		}
	}

	@Test
	void aRuleWithoutTheLookupIsAnErrorNotASilentPass() {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/shop");
		MockHttpServletResponse response = new MockHttpServletResponse();
		assertThatThrownBy(() -> CountryRule.block("DE").preHandle(request, response, new Object()))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("without the lookup");
		assertThatThrownBy(() -> new IpwhoAnnotationInterceptor().preHandle(request, response, new Blocked()))
			.isInstanceOf(IllegalStateException.class);
	}

	@BlockCountries("DE")
	static class Blocked {

	}

	// --- the IpwhoInfo parameter never comes from the request's own parameters ---

	@RestController
	static class TakesInfo {

		@GetMapping("/plain")
		String plain(IpwhoInfo visitor) {
			return "country=" + visitor.countryCode();
		}

		@GetMapping("/optional")
		String optional(Optional<IpwhoInfo> visitor) {
			return "country=" + visitor.map(IpwhoInfo::countryCode).orElse("none");
		}

		@GetMapping("/model")
		String model(@ModelAttribute IpwhoInfo visitor) {
			return "country=" + visitor.countryCode();
		}

	}

	@SpringBootConfiguration(proxyBeanMethods = false)
	@EnableAutoConfiguration
	@Import(TakesInfo.class)
	static class OrdinaryApp {

	}

	@SpringBootConfiguration
	@EnableAutoConfiguration
	@Import(TakesInfo.class)
	static class MvcSupportApp extends WebMvcConfigurationSupport {

	}

	@Test
	void anIpwhoInfoParameterIsNeverFilledFromTheQueryString() {
		for (Class<?> main : List.of(OrdinaryApp.class, MvcSupportApp.class)) {
			try (App app = Support.app(new FakeApi()).main(main).start()) {
				for (String path : new String[] { "/plain", "/optional", "/model" }) {
					Reply response = app.get(GERMAN, path + "?countryCode=AU&country=Australia&isVpn=false");
					assertThat(response.body()).as(main.getSimpleName() + path).isEqualTo("country=DE");
				}
			}
		}
	}

	// --- rules above a subclass ---

	@BlockCountries("DE")
	static class GuardedBase {

	}

	@RestController
	@BlockCountries("FR")
	static class InheritsClassRule extends GuardedBase {

		@GetMapping("/inherited")
		String inherited() {
			return SECRET;
		}

	}

	static class GuardedMethodBase {

		@BlockCountries("DE")
		public String overridden() {
			return SECRET;
		}

	}

	@RestController
	static class OverridesMethod extends GuardedMethodBase {

		@Override
		@BlockCountries("FR")
		@GetMapping("/overridden")
		public String overridden() {
			return SECRET;
		}

	}

	@Test
	void aSubclassRuleAddsToTheRuleAboveIt() {
		try (App app = Support.app(new FakeApi())
			.with(InheritsClassRule.class)
			.with(OverridesMethod.class)
			.start()) {
			assertRefused(app.get(GERMAN, "/inherited"), 403);
			assertRefused(app.get(GERMAN, "/overridden"), 403);
			assertThat(app.get(null, "/inherited").body()).contains(SECRET);
		}
	}

	// --- websockets ---

	@Configuration(proxyBeanMethods = false)
	@EnableWebSocket
	static class Sockets implements WebSocketConfigurer {

		@Override
		public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
			registry.addHandler(new TextWebSocketHandler(), "/socket");
		}

	}

	private static WebSocket connect(App app) throws Exception {
		return HttpClient.newHttpClient()
			.newWebSocketBuilder()
			.header("X-Forwarded-For", GERMAN)
			.buildAsync(URI.create("ws://127.0.0.1:" + app.port() + "/socket"), new WebSocket.Listener() {
			})
			.get(10, TimeUnit.SECONDS);
	}

	@Test
	void anApplicationWideRuleRefusesAWebsocketHandshake() throws Exception {
		try (App app = Support.app(new FakeApi()).with(Sockets.class).set("ipwho.block-countries", "DE").start()) {
			assertThatThrownBy(() -> connect(app)).isInstanceOf(ExecutionException.class)
				.cause()
				.isInstanceOfSatisfying(WebSocketHandshakeException.class,
						(ex) -> assertThat(ex.getResponse().statusCode()).isEqualTo(403));
		}
		try (App app = Support.app(new FakeApi()).with(Sockets.class).set("ipwho.block-countries", "FR").start()) {
			connect(app).abort();
		}
	}

	// --- setup mistakes ---

	private static void assertFailsToStart(Support.Builder builder, String message) {
		assertThatThrownBy(() -> builder.start().close()).hasStackTraceContaining(message);
	}

	@Test
	void setupMistakesFailAtStart() {
		assumeTrue(System.getenv("IPWHO_API_KEY") == null);
		FakeApi api = new FakeApi();
		assertFailsToStart(Support.app(api).set("ipwho.api-key", null), "set IPWHO_API_KEY");
		assertFailsToStart(Support.app(api).set("ipwho.api-key", "  "), "set IPWHO_API_KEY");
		assertFailsToStart(Support.app(api).set("ipwho.timeout", "0"), "ipwho.timeout");
		assertFailsToStart(Support.app(api).set("ipwho.timeout", "soon"), "ipwho.timeout");
		assertFailsToStart(Support.app(api).set("ipwho.cache-ttl", "-1s"), "ipwho.cache-ttl");
		assertFailsToStart(Support.app(api).set("ipwho.max-entries", "0"), "ipwho.max-entries");
		assertFailsToStart(Support.app(api).set("ipwho.block-countries", "Germany"), "two-letter");
		assertFailsToStart(Support.app(api).set("ipwho.block-countries", "UK"), "GB");
		assertFailsToStart(Support.app(api).set("ipwho.block-countries", "EU"), "not a country");
		assertFailsToStart(Support.app(api).set("ipwho.block-countries", "ß"), "two-letter");
		assertFailsToStart(Support.app(api).set("ipwho.allow-countries", ""), "empty");
		assertFailsToStart(Support.app(api).set("ipwho.block-countries", "DE").set("ipwho.refusal-status", "200"),
				"400 to 599");
		assertFailsToStart(Support.app(api).with(WrongCode.class), "GB");
		assertFailsToStart(Support.app(api).with(EmptyAllow.class), "empty");
		assertFailsToStart(Support.app(api).with(OwnMvcSupport.class), "WebMvcConfigurationSupport");
	}

	@Test
	void aKeyThatCannotBeSentFailsAtStartWithoutBeingQuoted() {
		assertThatThrownBy(() -> new IpwhoClient("secret\nkey", Duration.ofSeconds(1), Duration.ofHours(1), 1,
				new FakeApi(), null))
			.hasMessageContaining("can't be sent")
			.hasMessageNotContaining("secret");
	}

	@RestController
	static class WrongCode {

		@BlockCountries("UK")
		@GetMapping("/wrong")
		String wrong() {
			return "";
		}

	}

	@RestController
	static class EmptyAllow {

		@AllowCountries({})
		@GetMapping("/wrong")
		String wrong() {
			return "";
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class OwnMvcSupport extends WebMvcConfigurationSupport {

	}

	@Test
	void aWebFluxApplicationDoesNotStart() {
		new ReactiveWebApplicationContextRunner()
			.withConfiguration(
					AutoConfigurations.of(IpwhoAutoConfiguration.class, IpwhoWebFluxAutoConfiguration.class))
			.run((context) -> assertThat(context).hasFailed()
				.getFailure()
				.hasStackTraceContaining("Spring MVC"));
	}

	@Test
	void propertiesDoNotPrintTheKey() {
		IpwhoProperties properties = new IpwhoProperties();
		properties.setApiKey("secret-key-123");
		assertThat(Map.of("p", properties).toString()).doesNotContain("secret-key-123");
	}

}
