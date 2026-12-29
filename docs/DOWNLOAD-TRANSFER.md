# 0.8.9 candidate HTTPS download transfer

DownloadTransfer.fetch uses SecureHttps for checked public DNS, one resolving attempt per exchange, validated peers, platform TLS, SNI, endpoint verification, the shared one-transfer slot, cancellation and the 15-second deadline. DownloadPanel integrates the foreground flow and picker. Live network execution, Android filesystem and provider behavior are unverified.

## Owner contract

1. Use only an explicitly approved download following tracker, profile, tab generation and policy checks. Supply canonical top and destination HTTPS routes, the true private and sensitive flags, an empty dedicated app-private read/write FileChannel and either an independently trusted 32-byte SHA-256 digest or null to DownloadTransfer.create. Both routes must have the same origin and simple unescaped ASCII paths. Reject partial-state reuse across profile or process boundaries.
2. The caller must exclusively own the stage. Never open an existing user document as the stage. Use an opaque random app-controlled name in private no-backup storage with crash-orphan cleanup, scoped permissions and storage budgeting. Never use a remote filename, URL path or Content-Disposition to construct a local path. The adapter accepts no path. Staged bytes are plaintext in the supplied channel. Resolve encrypted temporary storage policy and key lifecycle before rollout. An opaque name alone supplies no confidentiality.
3. On a worker, call job.fetch with a new SecureHttps.Cancellation and a progress listener. Counts include a resumed prefix. Progress may reach total before EOF and integrity checks. Only a returned receipt authorizes the next step. Never treat an existing file or progress as proof of completion. Coalesce UI callbacks, keep them nonblocking and never log URLs, validators or data. A cancellation closes active sockets and is checked between disk and network blocks. A blocked filesystem operation or callback can delay cancellation.
4. After the worker stops, job.canResume decides whether an explicit retry is possible. Each attempt uses the same approved immutable route and a fresh cancellation handle. A partial prefix is kept only with a strong restricted ETag. Resume requires an exact [If-Range](https://www.rfc-editor.org/rfc/rfc9110.html#section-13.1.5) validator, 206 status, unchanged total, exact final range and remaining length. Refuse a 200 fallback, changed validators, redirects and mismatched prefixes. Up to eight attempts per transient job. Call job.discard after permanent cancellation, approval revocation or completion, then close and remove the private stage. Surface any cleanup failure.
5. Only a verified receipt supplies total length and lowercase SHA-256 after network hashing, full private-stage readback and comparison with the optional independent digest. Without that digest, verification detects local transfer discrepancies but cannot independently authenticate publisher intent. Require explicit destination consent, copy to the chosen provider, perform separate bounded final readback and handle partial writes before reporting a saved file. Never auto-open downloads.

## Limits and tests

Initial 200 with a positive, canonical Content-Length at most 32 MiB and exact EOF. Only identity coding. No chunked, content negotiation retries, multipart, cache, cookies, authentication, no-store or private responses. Anonymous GETs may still disclose request paths to the approved origin. Recheck file type and safe handling before publication. No extension or MIME trust is implied.

Tests use only synthetic streams and throwaway local files. They exercise cancellation, request headers, a 32 MiB generated body in a 16 MiB host heap, mismatched validators, corrupt prefixes, invalid framing, altered readback and digest mismatch. API compilation does not verify Android networking or device storage.

~~~bash
set -eo pipefail
mkdir -p out/download evidence
(java -jar "$ECJ" -proc:none -source 8 -target 8 -d out/download src/io/meek/bloodreader/{DownloadTransfer,SecureHttps,RouteGate,ImageRequest,NetworkDocument,FirstPartyTransport,FirstPartySession,StorageLifetime,CacheDisk,CacheOwner,SessionCookies}.java tests/{DownloadTransferTest,ImageRequestTest,SecureHttpsTest,ResponsePolicyTest,NoStoreHeaderTest,NavigationTest,RouteGateTest,FirstPartyTransport,FirstPartySession,StorageLifetime,CacheDisk,CacheOwner,NetworkDocument,SessionCookies}.java
for t in DownloadTransferTest ImageRequestTest SecureHttpsTest ResponsePolicyTest NoStoreHeaderTest NavigationTest RouteGateTest; do
 java -Xmx16m -Djava.io.tmpdir="$PWD/out" -cp out/download io.meek.bloodreader.$t
done) 2>&1 | tee evidence/download.log
set -eo pipefail
mkdir -p out/download-api
java -jar "$ECJ" -proc:none -source 8 -target 8 -bootclasspath "$ANDROID_JAR:$TOOLS/core-lambda-stubs.jar" -d out/download-api src/io/meek/bloodreader/{DownloadTransfer,SecureHttps,RouteGate,ImageRequest,FirstPartyTransport,FirstPartySession,StorageLifetime,CacheDisk,CacheOwner,NetworkDocument,SessionCookies}.java
echo "PASS API 36 compile only" | tee evidence/download-api.log
~~~
