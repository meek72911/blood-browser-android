# Session-scoped disk cache adapter

The foreground Activity can enable this for one normal session. See [navigation](CACHED-PAGE.md). Reuses CacheOwner for AES-GCM, anonymous public response policy, URL and validator handling. Only authenticated body records and a zero-byte lock file go in a dedicated [app-private no-backup directory](https://developer.android.com/reference/android/content/Context#getNoBackupFilesDir()). The random UUID filename is authenticated as associated data. The index, exact URL and validator never go to disk. Filesystem observers can still infer sizes, count and access times. No cross-session reuse, power-loss durability or secure flash erasure claim.

- From a worker, open with `CacheDisk disk = AndroidCacheDisk.open(context, optedIn, privateMode)`. Both disabled and private return null before accessing storage. The only supported slot is one normal-profile lifetime. A second active owner or clear operation must fail. Always close **disk**, including after an owner failure, before ending a session, starting private mode, switching profiles or clearing data.
- Use `disk.owner` and its session identity as in CACHE-OWNER.md. Recheck the current generation, privacy state, URL and tracker policy at lookup and before display. Never use a cached body alone as evidence that a document has no CSP. Block new remote subresources on cached or restored bodies until security metadata is reliably available.
- Opening purges abandoned records and destroys the previous [Android Keystore](https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec) alias before provisioning a fresh one. SessionStore has a different alias. Close destroys this key and removes records. For explicit clearing or normal-process orphan cleanup use `AndroidCacheDisk.clear(context)` after closing the disk. On error disable caching, report incomplete clearing and retry on the normal worker. Never silently claim deletion or fall back to plaintext. A process killed before cleanup may leave the alias and ciphertext until the next successful clear or open.
- Writes force a new file before a same-directory [atomic move](https://developer.android.com/reference/java/nio/file/StandardCopyOption#ATOMIC_MOVE). The existing owner permits up to four entries, 128 KiB aggregate and 65,536 bytes per plaintext body. The disk backend enforces bounds independently including the 28-byte nonce and tag overhead per record. Unknown names, symlinks, malformed or oversized records and unsupported operations fail closed. A failed key deletion still attempts file cleanup. No directories are traversed recursively.
- Device gates remain Android Keystore operation and key invalidation, concurrent process exclusion, process kill during commit or clear, ENOSPC and filesystem semantics on Android, no-backup verification and user-visible clearing errors. Host tests inject test-only AES keys and synthetic pages. They do not exercise Android Keystore.

## Reproduce

~~~bash
set -eo pipefail
mkdir -p out/disk out/disk-api
src=src/io/meek/bloodreader
files=("$src"/{CacheOwner,CacheDisk,SecureHttps,DownloadTransfer,ImageRequest,RouteGate,NetworkDocument,FirstPartyTransport,FirstPartySession,StorageLifetime,SessionCookies}.java)
java -jar "$ECJ" -proc:none -source 8 -target 8 -d out/disk \
    "${files[@]}" tests/{CacheOwnerTest,CacheDiskTest}.java
java -Djava.io.tmpdir="$PWD/out" -cp out/disk io.meek.bloodreader.CacheDiskTest
java -cp out/disk io.meek.bloodreader.CacheOwnerTest
java -jar "$ECJ" -proc:none -source 8 -target 8 -d out/disk-api \
    -bootclasspath "$ANDROID_JAR:$TOOLS/core-lambda-stubs.jar" \
    "${files[@]}" "$src/AndroidCacheDisk.java"
~~~
