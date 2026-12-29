# Tapping a search submit button

On a freshly loaded eligible public page, tapping a plain search button can open Blood's empty search editor. The button may explicitly declare type=submit or omit its type. The latter is the change in this milestone. Entering a term and choosing Review shows the full encoded address. A separate affirmative action is required to queue a request. Closing either dialog makes no request. The initial page field value is never copied into the editor.

## Scope

The native operation only reports the untrusted action and field name. It cannot send a request or run a page handler. Android checks the current page, immutable response eligibility, browser mode, exact renderer and paint identity, permitted URL syntax and same-origin destination before review and again checks the current context before granting the request. Private, no-store, cached and ineligible responses do not qualify. Cancellation or navigation invalidates an outstanding review.

One visible, supported HTML GET search field and a single unambiguous text button in the same form are required. The field name must be one of q, query, s, search, term, keyword or keywords. The parser must have encountered form, input, button, closing button and closing form in order. Visibility and position are checked against the retained layout and last displayed paint.

The exception is for a genuinely absent type attribute. A bare type, an empty value, a typo, reset or type=button does not qualify. Named buttons, disabled controls, alternate form owners, action or method overrides, extra fields, scripts on controls, hidden or obscured controls and POST remain outside this feature. A separate input of type=submit, a nested label element or a button with extra attributes may also be unsupported. The general button callback still requires an explicit type=button and a unique permitted id.

## Validation

The synthetic fixtures compare explicit and omitted types at 1×, 2.75× and 3×. Structural form discovery and actual hit testing are different operations. The former can describe more markup. Either may describe a cross-origin action, which remains untrusted until the Android route check. The host Activity test holds the single network worker, verifies that opening, typing and reviewing queue nothing, verifies cancellation, private mode, stale review and destination denial, then grants one request and cancels it before the worker can start. These checks do not establish website compatibility, Android Binder delivery or successful online submission on hardware.
