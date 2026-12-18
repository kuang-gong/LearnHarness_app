# StudySteps M0 verification

This is a personal Android feasibility build. The local acceptance run on 2026-12-18 used
synthetic model responses only. No live model, paid API call, ChatGPT sign-in or real account
was used. Both provider routes still require an owner-authorized test on a phone.

## 0.0.2-m0 browser sign-in repair

Use the [0.0.2 M0 release](https://github.com/kuang-gong/LearnHarness_app/releases/tag/v0.0.2-m0)
for phone testing. It has version code 2 and the same package and signing certificate as 0.0.1.
The signed APK is 10,076,066 bytes. Its SHA-256 is
`ece3a2ee590ec6dcf09df78cc41a525c428002677b28400be38f0c20bdc0e663`.

The reported browser failure was an HTTP timeout at the phone's own loopback address.
The prior UI hid pending authorization until an account existed and ignored repeat selection.
A timeout alone cannot distinguish background suspension, browser behavior or VPN filtering.

- While waiting, use the retry button or select the subscription again. The old callback
  closes and a fresh authorization page opens. Use only the newest page.
- A short foreground service keeps the loopback listener active for up to 150 seconds.
  Return to the app when the browser acknowledges the callback. A failed attempt leaves a
  retry action. Cancelling preserves the previously selected connection.
- If the same loopback timeout recurs, check whether the phone browser or VPN blocks local
  connections, or try a different trusted default browser. Never send the full URL, code or keys.

### Local checks for 0.0.2

The offline Android 16 emulator covered an interrupted first sign-in, screen recreation,
reselecting the subscription, immediate retry, refusal of stale requests, a callback after
12 seconds with the activity stopped, declined consent, expiry of the full 150-second
deadline, cancellation and service cleanup. Choosing an incomplete registration after a simulated exchange failure
reopened the browser and left the previous provider unchanged. A separate local fixture completed the second
account's token and identity checks. No account or authorization URL from a user was used.
To exercise the full wait in `ChatGptRetryJourneyTest`, pass `-e waitForAuthTimeout true` to
the instrumentation runner on a disposable offline emulator.

The JVM suite passed 120 tests and skipped two. Android instrumentation passed 130
tests and skipped six. Neither suite had failures.
Both lint variants had zero errors and 98 warnings. The release passed v2/v3 signing, ZIP alignment, R8 sample removal and all
40 pinned asset checks. The Android 16 emulator upgraded the signed 0.0.1 APK in place, retained
the original install time, launched 0.0.2 and displayed the subscription entry.
Phone browser behavior, subscription eligibility and live inference remain unverified.

## 0.0.1-m0 baseline build

| Property | Value |
| --- | --- |
| APK | `StudySteps-M0-0.0.1.apk`, 10,067,874 bytes |
| Android identity | `io.github.kuanggong.learnharness.m0`, version `0.0.1-m0` (1) |
| Platform | Android 8.0+ (API 26), target API 36 |
| App and source archive | `8e5ca9deeb298c6aebb280b0e8fcfe604e7ef323` |
| Final test tree | `904ab00d3cc2c38e90e7798ccfca107d0264ea82` (test-only changes since the APK) |
| Tools | JDK 21, Gradle wrapper, Android SDK 36 and Build Tools 36.0.0 |
| APK SHA-256 | `3b873e1213956a429646093229f7e0ed57a0e251ea4abeb378338575ccb01743` |
| Test certificate SHA-256 | `641d6df94c915ab20f7984f32eef2faad7582f91413dfe38413e7230d07617bc` |
| Source ZIP SHA-256 | `e280883d5baf9fe081da0e6b544c6dfb968e03bd1034756bad2ae4a79ab33641` |

The build uses its own application ID, data, OAuth display identity and local test signer.
Upstream APK installation and update actions are disabled. The signing material stays outside
the repository. The release is minified and non-debuggable. APK signature schemes v2 and v3,
ZIP alignment, archive integrity and the 40 pinned asset digests were verified. The R8 check
confirmed removal of upstream debug samples. The intentional M0 demonstrations remain available.
The separate source ZIP contains the 432 tracked files of the app commit, including licenses.

## Evidence

| Run | Passed | Skipped | Failed |
| --- | ---: | ---: | ---: |
| JVM debug unit tests | 118 | 2 | 0 |
| Android instrumentation on API 36 x86_64 | 129 | 6 | 0 |
| M0 unit subset, included above | 10 | 0 | 0 |
| M0 device subset, included above | 8 | 0 | 0 |

The skipped tests require external fixtures, desktop or LAN integration, or separate opt-in
process-death stages. AndroidJUnitRunner reported 135 cases, including six assumption skips.
Debug and release lint each reported zero errors and 98 warnings. Resource, accessibility,
localization and dependency warnings remain open. This run did not include a security audit.

- The signed release was installed on an Android 16 AOSP emulator. With network connectivity
  disabled, the app opened the study screen, explained both bundled pages in Chinese and
  returned one H1 hint for the sample attempt. Screenshots accompany the local guide.
- The separate debug package covered document and image preparation, page changes, rotation,
  consent, cancellation, model setup and offline transport behavior. An emulator camera check
  covered denied permission, capture after granting permission, preview and cache cleanup.
  No physical camera or older Android device was tested.
- Offline fixtures exercised streamed text, tool arguments and image payloads for custom
  Chat Completions and the subscription Responses transport. This checks request construction
  and response validation. It cannot establish account eligibility, service compatibility,
  real image understanding or teaching quality.

## Owner acceptance on a phone

Power off the computer and start with the bundled examples. In the M0 screen, select one
connection and a model supporting streamed output, images and tools. Use the provider's
HTTPS base URL for a custom API or authorize the subscription in the phone browser.
Authentication and model discovery require network access. Confirm the destination, model
and proposed content before each model request. A request can incur charges or use quota,
even if stopped. The M0 screen does not retry or switch providers automatically.

| Check | Acceptance criterion | Custom API | ChatGPT subscription |
| --- | --- | --- | --- |
| Text | The complete expected Chinese phrase is streamed without an image | Pending | Pending |
| Tool | The expected tool name and arguments pass validation without an image | Pending | Pending |
| Image | The model reads all four digits on the current preview, including leading zeros | Pending | Pending |
| Textbook | The explanation matches the selected page and changes when the page changes | Pending | Pending |
| H1 | One check of the learner's attempt is suggested without revealing the solution | Pending | Pending |

After the samples, try a non-sensitive unencrypted PDF and a photo containing a question
and an attempt. A file may be up to 25 MiB and a PDF up to 2,000 pages. The M0 screen sends
only a rendered image of the selected page or photo for image-bearing tests, together with
the test instructions. It omits learning history. User material has no canned offline answer.
Record the device, OS, route, model, check and sanitized outcome. Keep keys, callback URLs,
account details and private study material out of issue reports.

## Repeating the local checks

With the Android SDK available and an isolated API 36 emulator for device tests, use the
following Gradle tasks. Review skipped cases as well as failures. Local release signing is
a separate step and the private test key is not in the source tree.

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest
.\gradlew.bat :app:assembleRelease :app:lintDebug :app:lintRelease
.\gradlew.bat :app:connectedDebugAndroidTest
```

## Scope and attribution

The validation screen is temporary and does not save study history. M0 covers direct
explanation and the first hint level. Higher hint levels, a persistent textbook library
and complete localization are outside this milestone. Other inherited screens can behave
differently and are outside the single-request acceptance procedure.

Based on [Reasoned 1.4.3](https://github.com/kkgosu/reasoned/tree/5bd3f7de9a8c0b94f5942f0b5cfd714b14151b64),
with [Amos Blomqvist's LearnHarness](https://github.com/amosblomqvist/learnharness)
and the [Chinese personal edition](https://github.com/XYyyyy7219/learnharness/tree/e850978a439ceeaef6f21771480e8011c812a644)
as learning references. The pinned learning assets retain their own provenance.
See the [license](../LICENSE) and original notices in the corresponding source tree.
