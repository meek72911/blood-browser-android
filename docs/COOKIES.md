# 0.8.9 candidate session cookies

This version of the adapter was offline only. This describes the original isolated adapter. [The 0.9.3 reader](TEMPORARY-SESSION.md) adds more restrictive one-request rules. This limited subset follows [RFC 6265 path and expiry rules](https://www.rfc-editor.org/rfc/rfc6265.html#section-5.1.4) and the [Set-Cookie attribute and prefix reference](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie). It does not implement general browser cookie compatibility.

## Boundaries

- One opted-in normal-profile owner, one outstanding request. Profile identity, trusted top-level HTTPS origin and target HTTPS origin are separate keys. Both origins must be identical, including the exact host. Third-party contexts, sibling subdomains, private mode, query-bearing routes, sensitive requests and all redirect hops are denied. All records are partitioned, even without the Partitioned attribute. This differs from [CHIPS](https://web.dev/articles/partitioned-cookies), which also supports third-party contexts. No public-suffix or registrable-domain decisions are made. Domain attributes always fail.
- Require Secure, HttpOnly and SameSite=Strict. Only the network path can request a field value. No script accessor or setter exists. Require an explicit root path for the __Host- prefix. The default path is the request directory. Explicit Path must match the setting request. Use exact case-sensitive path boundaries, unreserved ASCII segments only, no slash aliases. Conflicting paths for the same name fail to prevent duplicate-name ambiguity.
- Standard decimal Max-Age takes precedence over strict IMF-fixdate Expires. Zero or negative lifetime removes that exact record. Deletion requires the same security attributes. All cookies expire within one hour, including session cookies. A rollback of either clock disables and clears the owner. Use epoch milliseconds and a monotonic clock including sleep, e.g. Android SystemClock.elapsedRealtime.
- Bounds are 32 total, eight per origin, eight fields per response, 1024 bytes per field, 64 per name, 512 per value and 4096 per outgoing header value. Reject over-cap inserts without evicting another origin. An oversized outgoing set returns no header, never a partial credential set. Unknown or duplicate attributes, malformed dates, non-ASCII, quoted values and controls are unsupported. No serialization or debug dump. Replacement, expiry and clearing wipe stored value buffers on a best-effort basis. JVM and network buffers may retain copies.

## Before any wiring

1. Require separate explicit consent, profile and site controls, and a trusted initiator. Never infer the initiating origin from a destination. An external VIEW, search, protected navigation, background image or redirect must not acquire first-party credentials. Enforce public DNS, transport trust, tracker policy, request generation and activity lifecycle independently. Disable all anonymous cache reads and writes, validators and history or session persistence for cookie-capable requests.
2. Call begin(profile, top, target, hop, sensitive) once for a vetted document request. A null request denies cookie access. Call headerForNetwork exactly once before the request. It returns a fresh value buffer or null. Never log or display this buffer. Wipe it after writing. An authenticated workflow must abort if required credentials are absent. A redirect response cannot be known in advance. The first approved endpoint can see credentials, but no redirected request may inherit them.
3. Only after a complete verified HTTP 200 and current privacy checks, call acceptFromNetwork(request, status, sensitive, rawField) separately for each Set-Cookie field. Never join fields or use a response header map that collapses duplicates. Pass any final no-store or protected state as sensitive. Reject redirections and private observations before mutation. Use end(request) on completion, cancellation or failure. New requests and clear invalidate stale tokens.
4. Use clearOrigin(profile, site) with a canonical site root to forget one origin. Clear all state on explicit data removal. Close the owner on logout, profile or privacy transitions, opt-out or end of session. Review logout semantics before activation because a deletion lacking required flags is rejected. Still needed before rollout are Android lifecycle tests, browser differential and relevant WPT cases, site-control UI and revocation, and independent verification that no cookies or personalized bodies reach logs, persistence or cross-site requests.

## Reproduction from checkout root

~~~bash
set -eo pipefail
mkdir -p out/cookies evidence
(java -jar "$ECJ" -proc:none -source 8 -target 8 -d out/cookies src/io/meek/bloodreader/{SessionCookies,SecureHttps,DownloadTransfer,RouteGate,ImageRequest,FirstPartyTransport,FirstPartySession,StorageLifetime,CacheDisk,CacheOwner,NetworkDocument}.java tests/SessionCookiesTest.java
java -cp out/cookies io.meek.bloodreader.SessionCookiesTest) 2>&1 | tee evidence/session-cookies.log
set -eo pipefail
mkdir -p out/cookie-api
java -jar "$ECJ" -proc:none -source 8 -target 8 -bootclasspath "$ANDROID_JAR:$TOOLS/core-lambda-stubs.jar" -d out/cookie-api src/io/meek/bloodreader/{SessionCookies,SecureHttps,DownloadTransfer,RouteGate,ImageRequest,FirstPartyTransport,FirstPartySession,StorageLifetime,CacheDisk,CacheOwner,NetworkDocument}.java
echo "PASS API 36 compile only, no wire integration" | tee evidence/session-cookies-api.log
~~~
