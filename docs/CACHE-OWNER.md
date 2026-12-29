# 0.9.1 anonymous cache transaction

The foreground opt-in path uses [sealed disk records](CACHE-DISK.md). No cross-session reuse or live HTTP test claim. Unit tests use a memory backend. Body records are sealed by JCA before reaching the injected backend. The index, exact URI and validator policy exist only in the current owner. Never serialize them.

1. Allocate a new owner and dedicated backend with an independent per-profile, per-session key only after explicit opt-in. Refuse private mode. Supply Android SystemClock.elapsedRealtimeNanos as the sleep-aware clock. The owner session must be passed by identity to lookups, transactions and the existing four-argument SecureHttps.fetch overload.
2. Only use after current tracker, profile, generation and exact route checks. Pass the navigation's sensitive flag to every call. Query-bearing URLs, redirects and nonpublic cache policies cannot qualify. Only anonymous top-level documents are considered. Never use for credentials, downloads, search forms or cookies. A fresh hit returns a private copy of the same bounded renderer bytes. A stale tag is a candidate only. Go and Reload never serve stale bytes or send conditional requests. The separate confirmation flow uses [conditional requests](CONDITIONAL-CACHE.md).
3. Explicit reload bypasses lookup. Begin evicts the exact previous key and supersedes the outstanding ticket. Cancel stale work. Commit once with a verified Page and final protection flag. A later no-store response must invalidate prior content. Recheck ownership before display. The current cap is four entries and 128 KiB of sealed bodies, including 28 bytes of overhead per record. Expiration is checked on access. Cleanup is best effort on backend failure. Close on opt-out, clear, private/profile changes and session end.
4. Each record uses a new random opaque ID authenticated as associated data, a provider-generated 12-byte IV and a 128-bit authentication tag. Tests inject a generated AES-256 key. Disk storage requires a separate [Android Keystore](https://developer.android.com/privacy-and-security/keystore) alias, authenticated [platform encryption](https://developer.android.com/privacy-and-security/cryptography), app-private no-backup atomic records, bounded reads, verified removal, orphan cleanup, key deletion, memory pressure and crash testing. Never reuse the session store key. Backend errors disable this owner with no plaintext fallback. No guarantee of RAM zeroization.
5. Before cookies, add host/public suffix, Secure, HttpOnly, SameSite, expiry, partition and clearing tests. Disable this anonymous policy once request identity varies. Downloads require destination consent, redirect validation, integrity checks, cancellable streaming and validator-bound resume in a separate owner. Never substitute these HTML records for file content.

## Integrated host reproduction

~~~bash
set -e
out=$(mktemp -d)
src=src/io/meek/bloodreader
java -jar "$ECJ" -proc:none -source 8 -target 8 -d "$out" \
  "$src"/{CacheOwner,SecureHttps,DownloadTransfer,ImageRequest,RouteGate,NetworkDocument,FirstPartyTransport,FirstPartySession,StorageLifetime,CacheDisk,SessionCookies}.java tests/{CacheOwnerTest,ResponsePolicyTest}.java
java -cp "$out" io.meek.bloodreader.CacheOwnerTest
java -cp "$out" io.meek.bloodreader.ResponsePolicyTest
~~~
