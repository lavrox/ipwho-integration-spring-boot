# IPWho.org for Spring Boot

IP geolocation for [Spring Boot](https://spring.io/projects/spring-boot), using the [IPWho.org](https://www.ipwho.org) IP geolocation API. Add the starter and each request carries the visitor's country, currency, time zone and VPN and Tor flags. Block or allow countries with one annotation.

No dependencies beyond Spring Boot and its own JSON library. For Spring MVC (servlet) applications; a WebFlux application is refused at start. Tested with Spring Boot 4.1 on Java 17 and Spring Boot 4.2 on Java 25, on Tomcat.

## Install

It is not on Maven Central yet. Until the first release, build it from GitHub into your local Maven repository:

```bash
git clone https://github.com/lavrox/ipwho-integration-spring-boot
cd ipwho-integration-spring-boot
mvn install
```

Then add it to an application that already uses `spring-boot-starter-webmvc`. Maven:

```xml
<dependency>
  <groupId>com.lavrox</groupId>
  <artifactId>ipwho-spring-boot-starter</artifactId>
  <version>0.1.0</version>
</dependency>
```

Gradle (with `mavenLocal()` in `repositories` until the first release):

```groovy
implementation 'com.lavrox:ipwho-spring-boot-starter:0.1.0'
```

## Set up

Get an API key from the [free plan](https://www.ipwho.org/free-plan) (2,000 lookups a day, no card), and keep it on your server:

```bash
export IPWHO_API_KEY=your-key
```

(or set `ipwho.api-key`). Without a key the application does not start. Your tests need one too: any text will do, for example `ipwho.api-key=test`, because requests from your own machine are never sent.

## Use

```java
import com.lavrox.ipwho.AllowCountries;
import com.lavrox.ipwho.BlockCountries;
import com.lavrox.ipwho.IpwhoInfo;

@RestController
class HomeController {

    @GetMapping("/")
    Map<String, Object> home(IpwhoInfo visitor) {   // take it as a parameter
        return Collections.singletonMap("country", visitor.countryCode());
    }

    @BlockCountries("AQ")
    @GetMapping("/shop")
    String shop() {
        return "Shop open";
    }

    @AllowCountries({ "AU", "NZ" })
    @GetMapping("/members")
    String members() {
        return "Members";
    }
}
```

Anywhere you have the request, `IpwhoInfo.from(request)` returns the same thing as an `Optional`.

## What `IpwhoInfo` holds

For the address `91.0.0.1`:

| Method | Example | |
| --- | --- | --- |
| `ip()` | `"91.0.0.1"` | The public address that was looked up. |
| `countryCode()` | `"DE"` | Two-letter country code. |
| `country()` | `"Germany"` | |
| `isEu()` | `true` | Is the country in the EU. |
| `currency()` | `"EUR"` | The currency of the country. |
| `timezone()` | `"Europe/Berlin"` | IANA time zone name. |
| `isVpn()` | `false` | VPN flag. |
| `isTor()` | `false` | Tor flag. |
| `data()` | `{geoLocation, timezone, currency, security}` | The API's reply as a read-only `Map`, with its own key names (for example `postal_Code`). |
| `error()` | `null` | Why there is no answer, if there is none. |

Any of them can be `null`. In the reply, `region` and `city` often are. Location from an IP address is an estimate, and a visitor using a VPN can appear to be in another country. The VPN and Tor flags are basic signals, not a fraud check.

## Block or allow countries

On a controller class or a handler method. Rules on both apply, as do rules on a superclass, an interface or an overridden method.

```java
@BlockCountries("AQ")                                        // 403 for these
@BlockCountries(value = "AQ", status = 451)                  // your own status
@AllowCountries(value = "AU", blockUnknown = true)           // only these
```

For a group of paths, matched by Spring MVC itself (write them without the context path):

```java
@Configuration
class CountryRules implements WebMvcConfigurer {
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(CountryRule.block("AQ")).addPathPatterns("/shop/**");
    }
}
```

For the whole application, in `application.properties`:

```properties
ipwho.block-countries=AQ
# or: ipwho.allow-countries=AU,NZ
# ipwho.block-unknown=true
# ipwho.refusal-status=451
```

Your own response, for every rule:

```java
@Bean
IpwhoRefusalHandler refusal() {
    return (request, response, visitor) -> response.sendRedirect("/not-available");
}
```

The application-wide lists cover every page of your app, so with them don't redirect to your own page (it would be refused too): write the response in the handler. A refused request never goes further, even if your handler writes nothing. A refusal is marked `Cache-Control: private, no-store`. If a CDN or page cache answers without running your app, your rules don't run, so don't let it cache the pages you guard.

### What each kind of rule covers

- **The application-wide lists** run in a servlet filter, so they cover every request to the application: controllers, static files, pages that do not exist, and the websocket handshake (a refused visitor gets the refusal and no socket). The filter runs before Spring Security's filters, so it covers the login and logout requests Spring Security answers itself.
- **Annotations and `CountryRule` paths** run inside Spring MVC. They never see a request that a filter answers by itself, such as Spring Security's login or logout. Don't rely on them for Actuator endpoints or websockets; use the application-wide lists. A streaming response is checked once, before it starts.
- **`CountryRule` paths are for your controllers, not for guarding static files.** Spring's static file handler tidies some paths that the pattern is compared with as written: with a rule on `/docs/**`, the file `static/docs/price.txt` is still served at `//docs/price.txt`. Use the application-wide lists, or serve such files from a controller.
- If Actuator runs on a separate management port, don't rely on any of these rules there.
- If your app extends `WebMvcConfigurationSupport`, Spring ignores `WebMvcConfigurer` beans, so add `CountryRule` in that class. With annotations the app refuses to start.
- `@WebMvcTest` slices don't load the starter: no rules run in them, and an `IpwhoInfo` parameter is filled from the request's query string there. Test with `@SpringBootTest`.

## When there is no answer

**By default, a visitor whose country is unknown is let through**, by both block and allow rules. This includes the case where your daily lookups have run out. Use `blockUnknown = true` (or `ipwho.block-unknown=true`) to refuse unknown visitors instead. That also refuses visitors on your own machine or private network, and every new visitor while lookups can't be made.

A country that is already known stays known: if a later lookup for that address fails or is refused, the last answer is used.

A failed lookup never fails the request (an exception thrown by your own `IpwhoClientIpResolver` or `IpwhoSkip` is an error like any other in your app). `error()` says what happened:

| `error()` | Meaning |
| --- | --- |
| `no_public_ip` | The address is private, local or missing. Nothing was sent. |
| `not_found` | The API does not recognise the address. |
| `skipped` | Your `IpwhoSkip` returned true. |
| `timeout`, `network_error`, `bad_response`, `http_500`, `runtime_unavailable` and similar | The lookup failed. It is tried again after a minute. |
| `invalid_api_key`, `missing_entitlement`, `rate_limit_exceeded`, `burst_limit_exceeded` and other [API refusals](https://www.ipwho.org/docs/gettingstarted/errors) (401, 403, 429) | The API refused. The starter stops calling for a minute (a second for the burst limit), then tries again. |

Failures are logged as warnings. Declare an `IpwhoErrorHandler` bean to send them elsewhere. Your key is never in them.

## Behind a proxy

The starter looks up `request.getRemoteAddr()`, which follows Spring Boot's [forwarded header handling](https://docs.spring.io/spring-boot/how-to/webserver.html). It is off unless Spring Boot recognises a cloud platform (Kubernetes, for example). Behind your own proxy or load balancer, with Tomcat, turn on the web server's handling:

Use the one for your version. Spring Boot 4.2 refuses to start with both.

```properties
# Spring Boot 4.1
server.forward-headers-strategy=native
```

```properties
# Spring Boot 4.2 (the 4.1 name, on its own, still works there, deprecated)
server.request.header.forwarded.strategy=web-server
```

Tomcat then believes `X-Forwarded-For` only from a connection made from a private address, and reads it from the right, past other private addresses. If your proxy has a public address, add its range, keeping the default private ones (`203.0.113.0/24` stands for your proxy's range):

```properties
server.tomcat.remoteip.internal-proxies=10.0.0.0/8, 192.168.0.0/16, 169.254.0.0/16, 100.64.0.0/10, fc00::/7, 172.16.0.0/12, ::1/128, 127.0.0.0/8, fe80::/10, 203.0.113.0/24
```

- **Too little** (handling off, or your proxy not in the list): the address looked up is your proxy's, so you get no country, or the proxy's country, with no error.
- **Too much** (addresses listed that are not your proxies, or visitors who reach the app from a private address with nothing adding to the header): a visitor can choose their own address and get past your rules.
- **`framework` strategy, or Jetty:** both take the left-most address in the header from whoever sends it. Use them only if your proxy replaces the header rather than adding to it.

On a host that puts the address in its own header, supply it yourself, and only if visitors can't reach your app except through that host:

```java
@Bean
IpwhoClientIpResolver clientIp() {
    return request -> request.getHeader("CF-Connecting-IP"); // only if Cloudflare is in front
}
```

The guide to [a visitor's real IP address](https://www.ipwho.org/guides/get-visitor-ip-address) covers common hosts.

## Lookups and caching

Each new visitor address uses one lookup (IPv6 addresses in the same /64 share one). The answer is kept in memory for 24 hours, and requests that arrive together share one lookup. A restart empties the cache, and each instance keeps its own. Bots have IP addresses too, so count their traffic when you choose a plan.

To make no lookup for some requests, match on the path Spring routes on:

```java
@Bean
IpwhoSkip skip() {
    PathPattern health = PathPatternParser.defaultInstance.parse("/health");
    return request -> health.matches(
            RequestPath.parse(request.getRequestURI(), request.getContextPath()).pathWithinApplication());
}
```

## Options

| Property | Default | |
| --- | --- | --- |
| `ipwho.api-key` | `IPWHO_API_KEY` | Sent in the `X-API-Key` header, never in the URL. |
| `ipwho.timeout` | `1500ms` | Longest a request waits for a lookup. |
| `ipwho.cache-ttl` | `24h` | How long an answer is kept. |
| `ipwho.max-entries` | `10000` | Most addresses kept in memory. |
| `ipwho.block-countries` | none | Refused on every request. |
| `ipwho.allow-countries` | none | The only countries let through, on every request. |
| `ipwho.block-unknown` | `false` | Whether those two lists also refuse an unknown country. |
| `ipwho.refusal-status` | `403` | Status of a refusal by those two lists. |

| Bean | Default | |
| --- | --- | --- |
| `IpwhoClientIpResolver` | `request.getRemoteAddr()` | Where the visitor's address comes from. |
| `IpwhoSkip` | none | Return true to make no lookup. Country rules then treat the country as unknown. |
| `IpwhoErrorHandler` | log a warning | Gets the error's `code()` and `status()`. |
| `IpwhoRefusalHandler` | a short text | Your own response to a refused visitor. |
| `IpwhoTransport` | JDK `HttpClient` | For tests or an outbound proxy. It must not follow redirects. |

## Privacy

The starter sends visitors' IP addresses to IPWho.org. IP addresses can be personal data, so say so in your privacy notice.

## Links

- [IPWho.org](https://www.ipwho.org)
- [Free API key](https://www.ipwho.org/free-plan)
- [API documentation](https://www.ipwho.org/docs)
- [Source](https://github.com/lavrox/ipwho-integration-spring-boot)

Built and run by [Lavrox](https://lavrox.com). MIT licence.
