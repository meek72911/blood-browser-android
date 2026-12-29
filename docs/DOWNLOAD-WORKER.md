# 0.8.9 foreground download handoff

The worker is independent of Activity, permissions and provider APIs. Its only network path is DownloadTransfer over SecureHttps. This is an isolated adapter. No Android picker, live request, Android filesystem or device lifecycle has been exercised here.

## Integration

1. Keep one current job per process. Construct `new DownloadWorker(getNoBackupFilesDir(), () -> ui.post(this::refreshDownloads))`. The listener can run under a worker lock. Only enqueue a refresh. Re-read the current worker snapshot on the UI thread, checking current Activity and profile ownership. No URL, token, filename, origin, provider or exception text appears in state callbacks. Don't log the digest.
2. Only after current route and tracker checks, provenance validation and explicit consent call `start(top, target, privateMode, sensitive, expectedSha256OrNull)`. The first two arguments are approved HTTPS routes, the optional digest is an independent 32-byte SHA-256. A false return denies the request. No implicit retry, queue of other jobs, foreground service or persistent task database.
3. A snapshot has state, bytes received, total and SHA-256 when verified. Byte counts are transfer progress only. READY means private bytes have passed integrity checks. It does not mean a user file has been saved. Show Pause when RUNNING and Resume when PAUSED. A truncated response with a verified strong ETag prefix can also enter PAUSED. Use pause(), resume() or cancel() explicitly. RESTART_REQUIRED means a pause left no safe checkpoint. A new download needs a fresh user action.
4. In READY invoke beginPicker() before launching ACTION_CREATE_DOCUMENT with CATEGORY_OPENABLE, application/octet-stream and a generic inert suggested name. Never trust server filenames or extensions. Cancel on launch failure, refusal, stale Activity or worker identity, absent write grant, unsupported URI or failed provider validation. Never create the picker automatically from an untrusted page. The UI owns the validated grant. No broad storage permissions or persisted grants are needed.
5. Only for the same live job in PICKING, call `save(() -> resolver.openOutputStream(uri,"wt"), hasReadGrant ? () -> resolver.openInputStream(uri) : null)`. Factories execute on the worker. It closes supplied streams, checks the staged hash before opening the destination, rechecks as it copies, and verifies bounded readback if provided. SAVED_VERIFIED means a matching digest and exact EOF. SAVED_UNVERIFIED means a write and close with no available readback. OUTPUT_INCOMPLETE means the destination may be absent, partial or incorrect, including a provider failure or cancellation after opening was attempted. Do not delete an arbitrary provider document automatically.
6. Call stop() from onStop. Only the explicit PICKING transition survives stop, allowing the system picker to take foreground. Call close() on destruction, profile or privacy changes, and whenever abandoning a job. It drops callbacks, cancels live sockets and schedules cleanup. Call cancel() on picker dismissal. An unresponsive external provider can delay cleanup and may require provider cancellation support before production rollout. A terminal or closed worker cannot be restarted. Wait for cleanup before allocating another job.

## Staging, cleanup and test limits

A random temporary file is opened under the supplied app-private no-backup directory. The filename is removed and its absence verified **before** the first network request. All writes go through the anonymous descriptor. No server filename, resume URL or validator is written to a named file. A process kill releases the descriptor. An empty file could remain if killed between creation and unlinking. This requires working unlink-while-open semantics. The anonymous file contains plaintext and depends on the OS storage boundary. This is neither file-level encryption nor a guarantee of physical erasure. Exclude private and sensitive transfers.

Host tests use the synthetic exchange seam, an ordinary temporary directory and simulated provider streams. They check unsupported policy, stale controls, one active slot, strong-tag pause and resume, no-tag restart, cancellation, onStop, picker survival, lifecycle disposal, modified staging bytes, output exceptions and missing or mismatched readback. Confirm Android filesystem unlink, real provider grants, cleanup after process death, disk exhaustion, UI state, host verification and explicit destination naming independently.

~~~bash
set -eo pipefail
mkdir -p out/worker evidence
(java -jar "$ECJ" -proc:none -source 8 -target 8 -d out/worker src/io/meek/bloodreader/{DownloadWorker,DownloadTransfer,SecureHttps,RouteGate,ImageRequest,FirstPartyTransport,FirstPartySession,StorageLifetime,CacheDisk,CacheOwner,NetworkDocument,SessionCookies}.java tests/{DownloadWorkerTest,DownloadTransferTest}.java
for t in DownloadWorkerTest DownloadTransferTest; do
 java -Xmx16m -Djava.io.tmpdir="$PWD/out" -cp out/worker io.meek.bloodreader.$t
done) 2>&1 | tee evidence/worker.log
set -eo pipefail
mkdir -p out/download-api
java -jar "$ECJ" -proc:none -source 8 -target 8 -bootclasspath "$ANDROID_JAR:$TOOLS/core-lambda-stubs.jar" -d out/download-api src/io/meek/bloodreader/{DownloadWorker,DownloadTransfer,SecureHttps,RouteGate,ImageRequest,FirstPartyTransport,FirstPartySession,StorageLifetime,CacheDisk,CacheOwner,NetworkDocument,SessionCookies}.java
echo "PASS API 36 compile only" | tee evidence/worker-api.log
~~~
