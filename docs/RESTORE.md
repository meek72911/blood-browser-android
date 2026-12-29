# Paused encrypted restore

Normal encrypted sessions remain optional. On the serialized storage queue, mark restore as paused before reading the selected Android AtomicFile, including a recovered backup. A new launch skips the read when paused. A short, oversized, invalid or unreadable record leaves automatic restore paused. The stream reader inspects at most 550,029 bytes including an overflow check. The 550,000-byte payload plus 28 bytes of encryption overhead is unchanged.

Use **Encrypted web tabs → Restore tabs** to retry manually. A successful restore replaces open normal tabs. Web addresses still wait for an explicit load. A change of profile, address, request, local routes or Activity can discard a late response. The existing save after activation clears the pause after a successful write. If saving fails, the prior record may remain and automatic restore can still be paused. No plaintext fallback is permitted. The pause marker contains no URL, title or error message.

**Forget** explicitly removes the saved session and web bookmarks after confirmation. Check for failure before assuming cleanup succeeded. Retest with device Keystore errors, forced process death, a damaged backup, fast profile switches, permission revocation and repeated restart on disposable data before relying on recovery.

The 0.9.8 worker verifies both the saved-session consent and pause marker in one preference snapshot immediately before reading, after decoding and before UI delivery. Losing either flag discards the result. This covers observed revocation during those stages. The two booleans cannot distinguish a remove-then-recreate cycle between checks. Keep the single serialized storage queue and test any additional writer against that limitation.
