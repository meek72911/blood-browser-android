# Origin limits for the anonymous cache

The normal profile's existing opt-in cache keeps up to four records and 131,072 sealed bytes. Each exact canonical HTTPS origin may now occupy at most two records and 65,536 sealed bytes. RouteGate requires a lowercase DNS host and implicit HTTPS port 443. Paths on that host share one budget. A subdomain receives its own budget. There is no registrable-domain or tracker grouping.

The cache charges the final UTF-8 document plus the existing 28 bytes of per-record sealing overhead. One record can therefore hold at most 65,508 document bytes. An accepted larger body up to 65,536 bytes remains displayable but bypasses storage. A reload still retires its exact old key first. Oversize alone does not delete a sibling. This deliberate tradeoff allows two maximum-size cache records from different origins to coexist. No file format, encryption, key, global limit or network body cap changes.

## Admission and lifetime

The owner holds its existing lock and scans at most four entries in access order. It first evicts the oldest record for the incoming origin until both local limits fit. Global pressure then uses the existing global LRU. With just two resident origins, both fit even at their individual maxima. With three or more, global LRU can still remove the last record of a different origin. Entries can still disappear through normal expiry, another origin's admission, explicit reload, privacy revocation, failed storage or clear.

Fresh documents and explicitly approved conditional 200 replacements use the same admission path. An accepted 304 refreshes policy in place without charging or writing a second record. Stale validators still occupy their full slot and ciphertext until eviction or expiry. No-store, private, sensitive, query and wrong-session exclusions remain unchanged. No new persistent origin index or on-disk identifiers are introduced. A failed eviction closes the owner. CacheDisk remains responsible for key destruction, refusing unexpected entries and reporting cleanup failure. Clear can be retried after the blocker is resolved.

This limit concerns only the HTTP cache. BrowserState's in-memory tab documents, history and opaque record identities are unchanged. There is no cross-profile or cross-session reuse. It does not limit cookies, downloads or browser memory as a whole.

## Validation

Run `bash build.sh` for the synthetic tests. The host disk fixture uses temporary files and an injected key provider. Android Keystore and physical storage still need verification.

The tests exercise same-origin and global LRU, concurrent occupancy at exactly both byte limits, oversized and multibyte bodies, precise freshness and validator expiry, privacy partitions, no-store replacement, 304 identity and 200 replacement. A blocked victim in a dedicated synthetic directory must disable the cache, surface failed cleanup, leave the unexpected directory intact and permit a clean reopen after recovery.
