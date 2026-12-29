# Top-level document adapter for 0.9.1

Use `CachedPage.load(owner, route, forceReload, sensitive, cancel)` off the UI thread. The return fields are `byte[] html`, `String url`, `boolean noStore`, `boolean imageAllowed`, `boolean fromCache` and `Object recordIdentity`. A fresh hit carries an opaque record identity for one cache owner. A network result has no identity. Never persist this token. A hit returns a new authenticated copy of the bounded renderer bytes. Successful network responses pass through the same NetworkDocument conversion as direct navigation. The exact final URL is rechecked against the initial HTTPS origin.

- Only pass an opted-in active normal-profile owner. When disabled or private, supply null. Keep the request anonymous. Never attach these records to a credentialed or cookie-enabled path. The trusted caller must recheck tracker policy, generation, profile, current tab and active cancellation before displaying any result, including cache hits.
- Serialize navigation for a given owner. Cancel the preceding operation before a replacement. Supply a new cancellation handle per operation. Revoke a profile with cancellation and session.close, then close the owning disk wrapper on the I/O worker. The adapter never shuts down an owner. An inactive owner fails closed. It does not trigger an implicit second request after an owner or provider failure.
- Sensitive requests and queries never read cache bytes or transmit validator metadata. A protected exact key is invalidated before fetching. The noStore flag carries explicit sensitivity, the server's no-store decision and inherited redirect privacy. A query in the initial URL alone retains the existing navigation history policy. Callers must explicitly mark a protected input sensitive, including when supplying null for the owner.
- Force reload bypasses lookup and evicts the matching entry before requesting bytes. A failed reload cannot fall back to its old body. Redirects cannot populate this cache. A query-free redirect destination also loses any older matching entry, including on protected no-store navigation. Cache hits always have imageAllowed false. For a network result that flag applies only to subsequent explicit image review for public HTML without query or policy ambiguity. It never grants script execution, automatic fetching or permission to bypass user review.
- A miss, an expired strong validator and a forced reload each call SecureHttps.fetch at most once. Its existing limited redirect behavior still applies. The explicit user-confirmed conditional action is separate from Go and Reload. The test seam accepts complete synthetic responses only and records invocation counts. No DNS or live HTTP exercise is required.
- Cancellation is checked before and after storage and transport operations. New records written while a cancellation occurs are evicted before returning an error. The UI must still reject any late result. A completed 200 is never retried in this adapter. Real owner lifetime, Android Keystore failures and device I/O latency still need integration validation.

## Reproduce offline

~~~bash
set -eo pipefail
mkdir -p out/host evidence
(java -jar "$ECJ" -proc:none -source 8 -target 8 -d out/host src/io/meek/bloodreader/{CachedPage,CacheOwner,CacheDisk,SecureHttps,DownloadTransfer,RouteGate,ImageRequest,NetworkDocument,FirstPartyTransport,FirstPartySession,StorageLifetime,SessionCookies}.java tests/{CachedPageTest,ConditionalCacheTest,CacheOwnerTest,CacheDiskTest,ResponsePolicyTest,DownloadTransferTest,ImageRequestTest,NoStoreHeaderTest,SecureHttpsTest,FirstPartyTransport,FirstPartySession,StorageLifetime,CacheDisk,CacheOwner,NetworkDocument,SessionCookies}.java
for t in CachedPageTest ConditionalCacheTest CacheOwnerTest CacheDiskTest ResponsePolicyTest DownloadTransferTest ImageRequestTest NoStoreHeaderTest SecureHttpsTest; do
 java -Xmx16m -Djava.io.tmpdir="$PWD/out" -cp out/host io.meek.bloodreader.$t
done) 2>&1 | tee evidence/cached-page.log
set -eo pipefail
mkdir -p out/api evidence
java -jar "$ECJ" -proc:none -source 8 -target 8 -bootclasspath "$ANDROID_JAR:$TOOLS/core-lambda-stubs.jar" -d out/api src/io/meek/bloodreader/{CachedPage,CacheOwner,SecureHttps,DownloadTransfer,RouteGate,ImageRequest,NetworkDocument,FirstPartyTransport,FirstPartySession,StorageLifetime,CacheDisk,SessionCookies}.java
echo "PASS API 36 compile only" | tee evidence/cached-page-api.log
~~~
