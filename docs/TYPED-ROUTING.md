# Typed HTTPS routing and automatic search

Run `bash build.sh` for the route tests. Use synthetic addresses and intercept requests when checking actual keyboard or browser behavior.

## Boundaries

- Only RouteGate.fromUserGo accepts the additional typed spellings. The canonical absolute gate, redirects, links, external intents, cookie and network implementations remain unchanged.
- Scheme and authority must be ASCII before folding. Only explicit HTTPS may spell the port as exactly 443. Bare public DNS shorthand remains portless. No Unicode host mapping, credentials, fragments, controls or private address exceptions.
- Raw non-ASCII suffix characters become UTF-8 percent escapes. Existing ASCII escapes, case, plus signs, empty queries and distinct Unicode sequences are retained. The final strict parser enforces the expanded 2,048-character limit and performs its existing whole-segment dot normalization. Raw URL spaces, invalid surrogate pairs, format and control characters remain unsupported.
- Address-shaped inputs rejected during validation do not become automatic searches. The fallback also rejects query assignments, internal dots, path or scheme punctuation, formatting controls and selected domain dot variants. This intentionally refuses some genuine searches such as slash-separated terms, emoji sequences using joiners and abbreviations containing multiple dots. Use the literal lowercase `search:` prefix to request those searches deliberately. Existing query length, syntax and control limits still apply.
- The Activity checks the exact original input against the canonical URL before granting typed-document provenance. Normalized spellings do not gain cookie-panel eligibility. Query-bearing addresses still use the existing address and history policy. The search guard does not make deliberate searches private or change history policy.

## Evidence

The final host suite includes 224 typed-address checks within 302 route checks. The six second-round ambiguous probes are rejected as implicit searches and each is accepted via deliberate search. The harness still checks normal multilingual words, questions, Mr. Bean, C# phrasing and numeric expressions. The independent WPT harness targets the strict link and absolute gates. It reports 22 mutual rejections, one accepted match and 26 policy rejections among 49 unmodified cases. The 32 adapted relative cases yielded eight matches and 24 policy rejections. No accepted invalid case or differing accepted href was reported.

The host suites do not contact a provider or run Android. API 36 compilation includes the external intent adapter. Actual keyboard, browser intent and device behavior require separate verification.
