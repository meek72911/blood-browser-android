# Download metadata and range recovery

## Why this matters

The foreground worker anonymously stages at most 32 MiB in a private unlinked file. A partial response with a strong ETag can authorize a later user-requested byte range, up to eight attempts. A matching SHA-256 supplied by the user is optional. Internal hashing alone cannot establish that two HTTP responses describe the same representation.

On the 096 baseline, a response could nominate its ETag, content range or length in the Connection field and still be used for a checkpoint or verified receipt. The download path also accepted underscored header aliases for framing and privacy fields. The tests isolate metadata acceptance. They do not demonstrate actual credential transmission.

## Candidate scope

Only the download branch of SecureHttps.Headers changes. A response may omit Connection or send one case-insensitive close value. Nominations, duplicates, proxy connection fields, explicit keep-alive, protocol upgrade, TE and names with underscores cause rejection. The rule applies before body consumption to initial 200 and resumed 206 responses. A refused response cannot establish a new checkpoint. On resume, the existing transfer code discards the old checkpoint before parsing, so rejection leaves no resumable record or receipt. Retry requires a new explicit download. Some otherwise usable servers sending persistent-connection metadata or unrelated underscored header names will be refused.

The document, image and site-session parsers retain their previous policies. Existing transfer limits, expected hash, range and validator matching, private file lifecycle and provider readback are unchanged. No new dependencies, permissions, service or automatic request.

## Evidence

Run `bash build.sh` for the DownloadMetadataTest host fixture.

The metadata matrix has 18 field variants across full and truncated 200 and 206 streams. A case fails if the transfer publishes a receipt, retains resumable or staged bytes, or reports body progress for the rejected response. Separate controls check explicit close and omitted Connection, correct resumed output, unaffected page parsing and foreground worker refusal before picking or saving. The fixture has no live traffic, account data or provider access. The JVM suites and API 36 compilation do not establish Android runtime behavior.
