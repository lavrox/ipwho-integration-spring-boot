# Contributing to ipwho-spring-boot-starter

Notes for maintainers. To use the package, see the [README](README.md).

## Development

Java 17 or later and Maven.

```bash
mvn verify                                   # real Spring Boot apps on Tomcat against a stand-in API
mvn verify -Dspring-boot.version=4.1.4       # the other Spring Boot line
bash scripts/check-package.sh                # installs it, then builds and starts example/ against it
```

CI (`.github/workflows/ci.yml`) runs the tests on Spring Boot 4.1 with Java 17 and Spring Boot 4.2 with Java 25, builds the sources and Javadoc jars, and runs the package check. It has no API key and makes no calls to api.ipwho.org.

`src/test/resources/reply-91.0.0.1.json` is a reply captured from the live API.

## The example

```bash
mvn install
IPWHO_API_KEY=your-key SERVER_FORWARD_HEADERS_STRATEGY=native mvn -f example/pom.xml spring-boot:run
curl -H 'X-Forwarded-For: 91.0.0.1' http://localhost:3000/
```

That setting lets the header stand in for a visitor's address while you test. See "Behind a proxy" in the README before using it anywhere else.

## Publishing to Maven Central

Once: verify the `com.lavrox` namespace at [central.sonatype.com](https://central.sonatype.com) (a DNS TXT record on lavrox.com), create a publishing token and put it in `~/.m2/settings.xml` as the server `central`, and create a GPG key whose public half is on a key server.

For each release, from a fresh clone of `main`: `mvn -Prelease deploy`, then publish the deployment in the Central portal. Before the first release, delete the "It is not on Maven Central yet" paragraph and its commands from the README, and the `mavenLocal()` note.

The version is in `pom.xml`, `IpwhoClient.VERSION`, `example/pom.xml` and the README.

## Layout

`src/main/java/com/lavrox/ipwho/` (`IpwhoClient` does the lookups and caching, `IpwhoFilter` runs them on each request, `Rule` decides refusals) · `src/test/` · `example/` · `scripts/check-package.sh`.
