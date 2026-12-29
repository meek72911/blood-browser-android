# Blood Browser for Android

This is an experimental ARM64 browser for small, public static documents. It is a source snapshot of Android 0.9.9. **Do not use it for accounts, secrets or everyday browsing.** It has no website JavaScript, general form support, general remote subresource loader, general cookie support, durable HTTP cache, media playback, background download manager or third-party extensions. Public Android browsing and device frame pacing have yet to be verified.

The isolated rendering service uses Blood for HTML, CSS, layout, font shaping, retained scene painting, text-link detection, section targets, simple search discovery and a restricted inline PNG or separately approved small PNGs. Android Java handles the Activity, tabs, prompts, public HTTPS policy, platform TLS, optional encrypted sessions and bitmap presentation. A small C bridge carries bounded commands over JNI. There is no WebView or remote image service.

## Using this build

Enter a public HTTPS URL or search words in the address bar. Only a narrow URL subset and up to 64 KiB of UTF-8 HTML or plain text are supported. Search may encounter challenges. Review the destination before opening text links. The overflow menu can submit certain one-field GET searches. On eligible pages you can also tap a fully visible search button with [an explicit or omitted submit type](docs/SUBMIT-TAPS.md) to open a blank query editor. Review the entire address before sending it. See [direct form review](docs/DIRECT-SEARCH.md). Query text is visible in the address. Private tabs cannot prevent network observers or keyboard software from seeing data.

The **Load page image** menu item checks for a small, fixed-size PNG on the current HTTPS origin. Review the address before sending a request. The parser accepts only a limited static HTML subset. Private, no-store, query-bearing and CSP-restricted pages are excluded. No automatic image loading. See [image approval and replacement](docs/IMAGE-CHOICE.md).

On eligible pages **Downloads** lists same-origin links without queries, including explicit download links. Review the full path before making a request. Only one public, anonymous foreground transfer up to 32 MiB is supported. Pause and resume require a compatible server. Changing tabs or leaving the app can discard the job. The private temporary file is unlinked before data arrives but its bytes are unencrypted. Pick a trusted destination and a name ending in .bin. You can enter an independently obtained [SHA-256 checksum](docs/DOWNLOAD-CHECKSUM.md) before transfer. A mismatch blocks the save picker. A separate SHA-256 readback comparison detects copy errors. It cannot establish that a file is safe. A provider error may leave an incomplete file. No automatic opening. The transport, file picker and upgrade behavior still need physical testing.

The retained renderer can now apply bounded text and class changes. The Android command path has no public script injection API and no public website runtime. The [native update test](docs/DOM-UPDATE.md) uses synthetic commands. Ordinary navigation remains anonymous. The only cookie-capable feature is the explicitly reviewed temporary reader. CSP diagnostics remain separate.

## Foreground page cache

Choose **⋯ → Encrypted page cache → Enable** in a normal tab. Revisit the same public address with **Go**. Eligible anonymous HTTPS documents can be reused while fresh for at most five minutes. The quota is four entries and 128 KiB total including encryption overhead. **Reload** always goes to the network. Cached pages cannot start remote images or downloads. Protected pages, query strings, redirects and ambiguous policies are excluded. A matching path on another host cannot hit.

Leaving the Activity, opening private tabs, forgetting the profile or changing the tracker filter turns the cache off. Open normal tabs are separate. Cleanup is asynchronous and can fail. Use **Clear files** to retry. The URL index lives only in memory. Abnormal exit can leave encrypted files and a key until the next successful purge. File sizes and timing remain observable. No offline restart or cross-session reuse. See [navigation](docs/CACHED-PAGE.md) and [storage](docs/CACHE-DISK.md).

The Blood rasterizer also avoids writing the white background twice on a newly initialized white viewport. The protection for dark canvases, isolated layers, display commands, clipping, damage tracking and work limits remains in place. Rendering is still CPU-based with Android bitmap presentation.

## Explicit cache validation

After a fresh cache hit in the current foreground session, choose **Check cached version**. The full URL appears before any request. An expired but still eligible record can send its strong ETag once. The server can use that identifier to recognize a visit. Only use this for public test content. A matching 304 reuses the authenticated cached body. A 200 can replace the displayed page. An unavailable, displaced or fresh record sends nothing. No redirects, automatic fallback request, credentials or new subresource permission. Reload continues to request a new copy.

The [button lookup](qa/button/README.md) maps a tap to an untrusted ID for a restricted visible HTML button. It checks the document and exact displayed paint sequence. It does not run site scripts. General form controls and web event dispatch are missing. The retained adapter in the Activity is internal and inactive without a trusted event receiver.

## Reproduce from source

Use Linux x86-64, Java 21, ECJ 3.41.0, Python 3, Bash, GNU binutils, GCC, clang and LLD 19. Install Blood 0.0.25 on PATH and Android SDK platform 36, Build Tools 36.0.0 and NDK r27c. Set JAVA_HOME, ANDROID_HOME, ANDROID_NDK_HOME and ECJ to the local JDK, SDK, NDK and ECJ jar respectively. The first build fetches locked Blood packages. Use empty native build directories.

~~~bash
python3 -B runtime/fetch.py --pinned
export JS_DEPS="$PWD/runtime/deps"
export JNI_INCLUDE="$JAVA_HOME/include" JNI_PLATFORM="$JAVA_HOME/include/linux"
export ANDROID_CLANG="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android28-clang"
export TOOLS="$ANDROID_HOME/build-tools/36.0.0"
export ANDROID_JAR="$ANDROID_HOME/platforms/android-36/android.jar"
bash native/build-retained.sh host ../host-build
bash native/build-retained.sh android ../arm-build
export HOST_JNI_DIR="$(realpath ../host-build/host)"
bash qa/jni.sh
python3 -B qa/inline-png/test.py "$HOST_JNI_DIR/libbloodsession.so"
python3 -B qa/image-ref/native.py "$HOST_JNI_DIR/libbloodsession.so"
python3 -B qa/image-ref/insert.py "$HOST_JNI_DIR/libbloodsession.so"
python3 -B qa/dom/update.py "$HOST_JNI_DIR/libbloodsession.so" qa/device/page.html
mkdir -p prebuilt/retained
cp ../arm-build/android/{libbloodsession.so,libbloodreader_jni.so,SHA256SUMS} prebuilt/retained/
bash build.sh
~~~

The Android build compiles the app and Java fixtures, checks the native pair and produces an **unsigned** APK. The manifest keeps the original application ID. This repository contains no signing material or APK. Building your own version does not make it an upgrade for an existing installation. Preserve any existing profile. Use a separate test environment.

The host checks exercise Linux JNI and synthetic documents. No real phone, 120 Hz, battery, GPU or Android site compatibility results are claimed. The local interaction fixture in qa/device/page.html is an open acceptance test. Only the built-in Interactive local page can dispatch this click. Opening the same HTML as a website leaves scripts disabled.

## Source and licenses

The renderer is derived from the [Context.dev Blood Browser engine](https://github.com/context-dot-dev/blood-browser/tree/a4db8767f4ca3d30289f93843266465476030320). Its retained packages include local Android integration and Devanagari fallback changes. The [engine MIT license](native/engine/LICENSE), [upstream third-party notices](native/engine/THIRD-PARTY.md) and [notices directory](notices) cover their respective components. The upstream notice also lists components outside this subset. Blood 0.0.25 uses the [Anomaly MIT terms](notices/BLOOD-LICENSE). Unicode and ICU data, the embedded Liberation Sans subset, unmodified Noto Sans Devanagari, AV1 tables, WHATWG material and WPT samples retain their own terms and attribution. See tests/WPT-LICENSE.md. No new blanket license for Android project code is granted by this snapshot.

The Unicode fallback includes Noto Sans Devanagari Regular 2.001 from Debian fonts-noto-core, unmodified file SHA-256 79a470365ccb210fa3c7d8d8ff2e005ef9d983cfd067f735a0caf7e15070ca9f, under the [SIL OFL](notices/NOTO-DEVANAGARI-OFL.txt). The generated HTML tables retain the [WHATWG license](notices/WHATWG-LICENSE.txt). See the [network test notes](docs/NETWORK.md) for WPT provenance. The upstream engine tree omits unrelated apps, tooling and upstream unit-test modules.

Historical comparison helpers under tests/*.py and native/verified-header/reader-scaled-android.h refer to a legacy scaled renderer. Its binary is excluded. Leave HOST_RENDER_SO unset for the current source build. The retained path uses session.h and the separate JNI tests above.

## Image selection in 0.9.3

The retained renderer can return up to four fixed-size image references for review. The Android browser process filters candidates by their declaration, origin and privacy settings. When more than one qualifies, select one, review its full URL, then choose **Load image** or **Cancel**. A live document can make up to four explicitly confirmed attempts, including failures. Its accepted PNG payloads together must fit 12 KiB and 16,384 decoded pixels. A foreign first entry no longer prevents selection of a later eligible one. A page can still be rejected in full. See [review protocol and tests](docs/IMAGE-CHOICE.md).

Hit testing also handles a narrow class of nonpainting overlays that cannot intercept touches. General stacking, transforms, dynamic style and JavaScript remain unsupported. The Android libraries were cross-compiled. Host tests use Linux JNI. No performance claim is made for a physical screen.

## Temporary site session

In a normal tab with the encrypted cache off, enter an eligible public HTTPS address directly and choose **Temporary site session**. The separate plain-text panel can use a restricted set of first-party session cookies. Confirm every request, including reloads. Leaving the Activity ends the session. No account login, password entry, persistent sign-in or tracking protection guarantee. See [conditions, tests and limitations](docs/TEMPORARY-SESSION.md).

Upstream notices reproduce the original relative paths. Some paths refer to packages or corpora omitted from this snapshot. See the included font, AVIF and Blood notices under [notices](notices/).

## Grouping tabs

Open **Tabs → Manage tab groups** to create a name for the current tab, move it to an existing group or edit its current group. The list puts tabs from the same group together. Ungrouping leaves every tab open. [Storage limits and migration](docs/TAB-GROUPS.md) describe when names can survive a restart.

## Article scrolling and storage

The app can [reuse rendered rows](docs/ARTICLE-SCROLL.md) while scrolling some plain, unstyled articles. Most fractional scales use direct painting. See [2.75× scrolling](docs/FRACTIONAL-SCROLL.md) for a narrow exception. The optional encrypted cache enforces [per-origin limits](docs/ORIGIN-QUOTA.md) and restricts each replacement to [the authorized URL](docs/RECOVERY-BOUNDARY.md). Test on disposable profiles. Storage, performance and recovery still need physical device testing.

## Typed addresses and recovery

Enter a public ASCII hostname with a Unicode path such as `https://example.org/पुणे`. [Typed HTTPS rules](docs/TYPED-ROUTING.md) handle explicit HTTPS port 443 and reject some ambiguous searches. Use `search:` only to deliberately send public words to the search provider. [Download metadata checks](docs/DOWNLOAD-BOUNDARY.md) reject ambiguous resume validators. Some persistent-connection servers will be refused. If an encrypted session pauses, [retry from the menu](docs/RESTORE.md) using a disposable profile.

## Local interaction and history export

From a normal local page on Android 10 or later, choose **⋯ → Interactive local page → Update**. This exercises a [single built-in document](docs/INTERACTION.md) with its own isolated Blood renderer and a separate AndroidX JavaScriptEngine 1.1.1 isolate supplied by the installed WebView provider. The provider supplies JavaScript only. Blood paints the page. The isolate runs one fixed click handler and a Promise. Two authorized mutations change the panel label and height. The final result becomes visible only after native readback. External documents, private tabs and extensions have no access. The search form on this local exercise is inert. Compatible device and provider tests are pending.

The browser now supports [export of tab history](docs/HISTORY-EXPORT.md) to a new, empty text document through the Android picker. Review the eligible site origins before choosing a file. A partial or complete copy can remain after cancellation.

The runtime build checks all 18 dependency hashes in runtime/dependencies.lock, embeds their license texts and ships their [component inventory](runtime/DEPENDENCIES.txt). The upstream WebView provider itself is supplied by the device. This source snapshot includes no downloaded archives, personal data or credentials.
