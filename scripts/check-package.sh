#!/usr/bin/env bash
# Installs the starter into the local Maven repository, then builds the example app against it
# the way a user would, starts it and calls it. It makes no lookups: requests from this machine
# are never sent to the API.
set -euo pipefail
cd "$(dirname "$0")/.."

# The version in the User-Agent header must be the version being packaged.
version=$(mvn -B -ntp -q help:evaluate -Dexpression=project.version -DforceStdout)
grep -q "VERSION = \"$version\"" src/main/java/com/lavrox/ipwho/IpwhoClient.java

mvn -B -ntp -q install -DskipTests
mvn -B -ntp -q -f example/pom.xml clean package

jar=example/target/ipwho-example-0.0.0.jar
log=example/target/app.log

# Without a key the app must not start.
if env -u IPWHO_API_KEY PORT=38765 timeout 60 java -jar "$jar" >"$log" 2>&1; then
	echo "the app started without a key" >&2
	exit 1
fi
grep -q 'set IPWHO_API_KEY' "$log"

IPWHO_API_KEY=not-a-real-key PORT=38765 java -jar "$jar" >"$log" 2>&1 &
app=$!
trap 'kill "$app" 2>/dev/null || true' EXIT
for _ in $(seq 60); do
	curl -sf http://127.0.0.1:38765/ >/dev/null && break
	sleep 1
done

curl -sf http://127.0.0.1:38765/ | grep -q '"error":"no_public_ip"'
curl -sf http://127.0.0.1:38765/shop | grep -q 'Shop open'
test "$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:38765/anz)" = 403
echo "package check passed"
