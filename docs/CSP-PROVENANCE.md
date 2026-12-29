# Response CSP provenance candidate

Isolated Java diagnostics only. No product dependencies, network, report dispatch, page execution, browser integration or persistent state. The existing application must keep its current CSP and image checks. A policy restricts behavior and never enables JavaScript. The execution gate always returns false.

## Owner boundary

- Only a trusted response owner may supply `Source.COMPLETE_HTML_200_NO_META` after a verified final HTML 200, complete raw header multimap, no redirect, and a trusted check excluding a CSP meta declaration or ambiguous markup. Preserve all repeated field names and values in parallel arrays. Neither an untrusted renderer nor page JavaScript can attest to this. Missing or collapsed header metadata, the old boolean hasCsp flag, a cache record, or a restored body cannot establish absence.
- Supply a fresh opaque non-interned object per committed document as the identity token. On any navigation, history restoration, process replacement or profile change discard that token. Resource matching requires the same object by identity and exact current document URL. Do not expose tokens, URLs or raw header data to scripts or diagnostics. No policy state serialization is supported.
- Only literal canonical HTTPS DNS URLs with lowercase hosts and simple ASCII paths are recognized. No credentials, ports, queries, fragments, escaped separators or dot aliases. This lexical check supplies no authority to fetch. Independently apply the production route, consent, private context, generation, tracker, peer, DNS, redirect, TLS and media checks.

## Interpretation

| Result | Meaning |
| --- | --- |
| ABSENT | Complete verified response, no CSP fields. No affirmative resource permission. |
| BLOCK_ALL | All covered external script element and image paths have an effective none rule. It says nothing about other resource classes. |
| REPORT_ONLY | Only monitoring policies. Their rules are separate and never grant or impose execution authority. |
| RESTRICTED | Recognized enforcing policy. At least one covered resource is self or unspecified. Inspect each rule separately. |
| REFUSED | Unknown, incomplete, unsupported or ambiguous provenance. Neither a self match nor an image review candidate can result. |

The evaluator accepts a single quoted self or none per directive. For an external script element, script-src-elem takes precedence over script-src, then default-src. Images use img-src then default-src. A directive override applies within one policy. Multiple enforcing fields intersect after fallback. Monitoring fields intersect separately. Rule.UNSPECIFIED never counts as an affirmative self match. No inline script, event attribute, eval, worker, nonce, hash, host list or scheme-source handling is supported.

matchesSelf only describes a supported source-list match. It is never a fetch or execution grant. imageReviewCandidate additionally requires an explicit enforcing self match and no monitoring fields. Refusing review when monitoring is present is a conservative product choice, independent of the monitoring semantics. For existing pages without CSP this standalone classifier does not alter the app's previous review path.

The parser rejects unsupported directives, repeated directives in a field, combined comma lists, malformed syntax and legacy aliases. Limits are four policy fields at 512 ASCII characters each, 128 total response fields and 32 KiB of estimated header lines. A trusted framing parser must still check actual byte counts. The subset deliberately rejects many valid policies. There is no claim of general CSP compliance.

## Standards and coverage

The normative comparison points are the W3C CSP Level 3 sections on [enforcing and report-only headers](https://www.w3.org/TR/CSP3/#policy-delivery), [directive fallback](https://www.w3.org/TR/CSP3/#directive-fallback-list), [source matching](https://www.w3.org/TR/CSP3/#match-url-to-source-expression), [multiple policies](https://www.w3.org/TR/CSP3/#multiple-policies) and [meta delivery](https://www.w3.org/TR/CSP3/#meta-element). Future integration requires independent [web-platform-tests CSP cases](https://github.com/web-platform-tests/wpt/tree/master/content-security-policy), transport metadata retention, reliable meta discovery, cache lifecycle tests and Android sandbox review. No WPT data is copied or executed here.

The deterministic synthetic suite enumerates 81 directive fallback combinations, malformed or unsupported fields, report-only separation, policy intersections, header limits, exact identity checks and document change rejection. Host checks and Android API compilation are separate.

~~~bash
set -eo pipefail
mkdir -p out/csp-host evidence
(java -jar "$ECJ" -proc:none -source 8 -target 8 -d out/csp-host src/io/meek/bloodreader/CspProvenance.java tests/CspProvenanceTest.java
java -Xmx16m -cp out/csp-host io.meek.bloodreader.CspProvenanceTest) 2>&1 | tee evidence/csp.log
set -eo pipefail
mkdir -p out/csp-api evidence
java -jar "$ECJ" -proc:none -source 8 -target 8 -bootclasspath "$ANDROID_JAR" -d out/csp-api src/io/meek/bloodreader/CspProvenance.java
echo "PASS standalone CSP API 36 compile only" | tee evidence/csp-api.log
~~~
