# Conditional document validation in 0.9.1

The app offers one explicit check only after an eligible session cache hit. The confirmation binds the URL, session, browser entry and opaque record identity. The worker checks identity under the owner lock before selecting a validator. A displaced version cannot send its successor’s ETag. The UI cancels on pause, layout invalidation, navigation or profile change.

A matching 304 authenticates and returns the prior bytes. One full 200 response may replace the page after the normal bounded checks. No subsequent automatic request or redirect is allowed. A no-store replacement loses the stored record and remains transient. Neither response grants image, download or script authority. The metadata-only branch below remains an isolated test path. Run bash build.sh for both worker variants. Real Android site and storage behavior is unverified.

## Earlier metadata-only contract (isolated tests)

## Integration contract

1. Use CacheOwner on a worker thread for the current opted-in normal profile. The existing storage contract still applies. No credentials, cookies, private or sensitive navigation, queries, redirects, CSP responses, variable representations or authenticated workflows. Bypass this adapter for a forced reload. The UI must supply the same exact route and session that produced the stored page.
2. First try a fresh owner.lookup. If this misses and there is an eligible stale validator, call `owner.refresh(owner.session, route, sensitive, stillAllowed, cancel)` once. The BooleanSupplier must be a fast thread-safe read of current authorization, generation, route, anonymous status, tracker rules and profile. Never read Android view state from that callback. Cancel the shared Cancellation handle immediately when eligibility changes. The request generation is checked again after DNS and TLS and before writing. Use a fresh cancellation object for every new operation.
3. A true result means that the stored metadata has been renewed. Fetch the bytes only via a new owner.lookup, which checks fresh policy and authenticates the sealed record including its identity. A tampered record still returns null. Recheck the route and generation before display. Cached bytes never authorize extra remote image fetches.
4. On rejection do not serve stale bytes. A failed validation discards its candidate while owned. A newer full transaction supersedes the validation without allowing a late result to replace the new entry. The adapter neither retries nor follows redirects. A server returning 200 for an updated representation requires a separate approved full request. A 304 on the ordinary GET parser remains an error. Never persist or log the ETag.

## Narrow acceptance policy

The starting point is [HTTP validation](https://www.rfc-editor.org/rfc/rfc9111.html#section-4.3.4), [freshness computation](https://www.rfc-editor.org/rfc/rfc9111.html#section-4.2.3) and [304 response semantics](https://www.rfc-editor.org/rfc/rfc9110.html#section-15.4.5). This implementation intentionally accepts a smaller subset.

- Only an expired previously fresh policy with the same exact canonical HTTPS URL, same profile capability and a strong restricted ASCII ETag can issue If-None-Match. The original ten-minute corrected-age horizon is absolute across all renewals.
- A single solicited 304 must end after the header section and close. Reject all bodies and framing fields including Content-Length, even if a legitimate server supplied a representation length. Reject unknown headers, changed security or privacy policy, cookies, credentials and representation variation. Connection is restricted to close.
- Require exactly matching ETag and Content-Type, identical content coding (absent means identity), a strictly newer valid HTTP Date, explicit public and numeric max-age. Age is optional and bounded. Correct for response delay and apparent age. A renewed response must still be fresh at commit. The existing five-minute freshness cap remains in force. The prior ten-minute horizon can shorten the new window further.
- Real sites can omit Content-Type and other representation metadata in valid 304s or send unrelated operational headers. Those cases currently fail closed. Broader compatibility needs representation metadata merge policy, field-by-field tests and differential validation. This adapter never treats an opaque validator as proof of cryptographic content integrity.

## Initial 200 admission

The initial public response and its 304 validation both permit at most one Connection field containing only close. A field naming ETag or Cache-Control could make it [hop-by-hop metadata](https://www.rfc-editor.org/rfc/rfc9110.html#section-7.6.1) and disqualifies the response. The 200 also rejects connection-specific aliases, headers containing underscores, ambiguous CSP names, and legacy policy headers for both body reuse and validator admission.

An exact legacy, enforcing or report-only policy field (including underscore aliases) sets hasCsp. Decoded HTML containing a NUL, http-equiv or http_equiv also sets that conservative signal. This can reject harmless text, comments or refresh metadata. This lexical check cannot prove a policy is absent and must not be used to authorize execution. Plain text rendered through escaping remains eligible on the other checks. Tests exercise both identity and gzip paths.

## Reproduce the metadata checks

~~~bash
set -eo pipefail
mkdir -p out/host evidence
(java -jar "$ECJ" -proc:none -source 8 -target 8 -d out/host src/io/meek/bloodreader/{CacheOwner,CacheDisk,SecureHttps,DownloadTransfer,RouteGate,ImageRequest,NetworkDocument,FirstPartyTransport,FirstPartySession,StorageLifetime,SessionCookies}.java tests/{ConditionalCacheTest,CacheOwnerTest,CacheDiskTest,ResponsePolicyTest,DownloadTransferTest,ImageRequestTest,NoStoreHeaderTest,SecureHttpsTest,FirstPartyTransport,FirstPartySession,StorageLifetime,CacheDisk,CacheOwner,NetworkDocument,SessionCookies}.java
for t in ConditionalCacheTest CacheOwnerTest CacheDiskTest ResponsePolicyTest DownloadTransferTest ImageRequestTest NoStoreHeaderTest SecureHttpsTest; do
 java -Xmx16m -Djava.io.tmpdir="$PWD/out" -cp out/host io.meek.bloodreader.$t
done) 2>&1 | tee evidence/conditional.log
set -eo pipefail
mkdir -p out/api evidence
java -jar "$ECJ" -proc:none -source 8 -target 8 -bootclasspath "$ANDROID_JAR:$TOOLS/core-lambda-stubs.jar" -d out/api src/io/meek/bloodreader/{CacheOwner,SecureHttps,DownloadTransfer,RouteGate,ImageRequest,NetworkDocument,FirstPartyTransport,FirstPartySession,StorageLifetime,CacheDisk,SessionCookies}.java
echo "PASS API 36 compile only" | tee evidence/conditional-api.log
~~~
