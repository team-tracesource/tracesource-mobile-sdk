# TraceSource mobile SDK

Staff schedules, photo checks of your products, and contextual in-app help walkthroughs, inside your own Android or iPhone app. Take one or more.

**Version 0.1.0, not published. The API behind it can give out tokens, but that is not released, and no staff call is built yet. Until then, use the mock server in this repository.**

| Module | What it does | Android | iPhone |
|---|---|---|---|
| Core | Tokens, calls, retries, errors, offline copy | `core` | `TraceSourceCore` |
| Scheduling | Shifts, days off, leave, swaps, clock in and out | `scheduling` | `TraceSourceScheduling` |
| Scheduling UI | A ready My shifts screen. Optional. | `scheduling-ui` | `TraceSourceSchedulingUI` |
| TraceSight | A photo of an item, and a result for each region that was set up | `tracesight` | `TraceSight` |
| TraceSight camera | The phone's camera | `tracesight-camera` | in `TraceSight` |
| TraceSight UI | The ready screens of a check. Optional. | `tracesight-ui` | `TraceSightUI` |
| Help | 0-credit local walkthrough matching, privacy sanitizer, Help Hub state | `help` | `TraceSourceHelp` |
| Help Compose UI | 1-line Jetpack Compose spotlight overlay and Help Hub sheet. Optional. | `help-compose` | — |
| Help XML UI | 1-line Android XML Views spotlight overlay and target scanner. Optional. | `help-xml` | — |
| Help SwiftUI | 1-line SwiftUI spotlight overlay and Help Hub sheet. Optional. | — | `TraceSourceHelpUI` |

The ready screens share one `TraceSourceTheme` (`ui`, `TraceSourceUI`), which comes with them. **An app that takes only scheduling or help has no camera code and asks for no camera permission.** The build checks this on Android.

It needs Android 7 (API 24) or iOS 15. The logic is written once, in Kotlin. Swift apps get normal `async` functions and Swift errors.

## Keys and tokens

**Never put a `ts_sk_…` server key in an app.** Your app asks your own server, your server asks TraceSource for a 15-minute token for the person who is signed in, and your app hands that token to the SDK as an `EndUserToken`, with all five values of the answer: the token, when it ends, `test` or `live`, the customer and the person. Your server must decide who the person is from its own sign-in, never from what the phone says.

The call from your app to your server carries only your own sign-in. **Send no person or customer id with it**: your server knows both. The SDK never sends a customer id to the API either, because the token names it.

The SDK keeps the token in memory, asks for a new one when needed, and refuses a token made for someone else, or a live token in a test app.

## Add it to your app

Nothing is published yet, so build it here first, and use the folder it makes.

**Android.** Run `./gradlew publishAllPublicationsToBuildRepository`. Then, in your app:

```kotlin
// settings.gradle.kts, in dependencyResolutionManagement { repositories { ... } }
maven("/path/to/tracesource-mobile-sdk/build/repo")

// build.gradle.kts of the app. Take only what you use.
implementation("co.tracesource.sdk:scheduling-ui:0.1.0") // or scheduling, without screens
implementation("co.tracesource.sdk:tracesight-ui:0.1.0") // or tracesight, without screens and camera
implementation("co.tracesource.sdk:help-compose:0.1.0")  // 1-line Jetpack Compose Help Intelligence
implementation("co.tracesource.sdk:help-xml:0.1.0")      // 1-line Android XML Views Help Intelligence (no Compose)
```

Tried with Android Gradle plugin 9.1, Kotlin 2.4 and `compileSdk` 36. **The oldest Kotlin is 2.1.20**; `scripts/check-oldest-kotlin.sh` builds an app with it. On Kotlin 2.2 or older, times need `optIn.add("kotlin.time.ExperimentalTime")` in your `compilerOptions`. A Kotlin Multiplatform app that builds for iPhone needs Kotlin 2.4.

**iPhone.** Run `scripts/build-apple.sh`. In Xcode, choose *Add Package Dependencies*, then *Add Local*, and pick this folder. Add `TraceSourceSchedulingUI`, `TraceSightUI`, or both to your app. Tried with Xcode 26.

## Android

```kotlin
// Make one for the whole app and keep it.
val sdk = TraceSource(
    context,
    TraceSourceConfig("https://api.example.com/api/v1", DataMode.Test),
) { myServer.traceSourceToken() } // your own sign-in goes with it, no ids; returns EndUserToken

val session = sdk.session(Person(customerId = "hotel-12", userId = "emp-101"))

// The ready screen
MyShiftsScreen(session.scheduling, names = ShiftNames(role = ::roleName, site = ::siteName))

// Or your own
val list = session.scheduling.shifts(from, to)
```

If your app supports Android 7, turn on [core library desugaring](https://developer.android.com/studio/write/java8-support#library-desugaring). The build tells you if it is missing.

## iPhone

```swift
import TraceSourceSchedulingUI
import TraceSourceScheduling

// Make one for the whole app and keep it.
let sdk = try TraceSource(baseURL: "https://api.example.com/api/v1", mode: .test) { _ in
    try await myServer.traceSourceToken() // your own sign-in goes with it, no ids; returns EndUserToken
}
let session = try sdk.session(for: Person(customerID: "hotel-12", userID: "emp-101"))

// The ready screen
MyShiftsView(scheduling: session.scheduling, names: names)

// Or your own
let list = try await session.scheduling.shifts(from: from, to: to)
```

## TraceSight

TraceSight is made for a **fixed camera or a stand**, and that is the default. The engine looks for each landmark within about 24 pixels, so the camera must see the item from nearly the same place as in the good photo.

```kotlin
TraceSightScreen(session.tracesight, productId = "test-product", title = "Test product", nextItemId = ::readSerialNumber)
```

```swift
import TraceSightUI

TraceSightView(sight: session.tracesight, productID: "test-product", title: "Test product", nextItemID: readSerialNumber)
```

`test-product` is there for every customer with a test key. The item ids `test-pass`, `test-fail`, `test-review` and `test-retake` give that answer, and any other gives a review. An item id is at most 100 letters (A to Z), digits and `. _ : -`; the server refuses others.

On iPhone, add `NSCameraUsageDescription` to your app. On both phones the ready screen asks for the permission.

- **Only the server gives a result.** The phone checks light, shine, place and blur, and asks for a new photo. It never says pass or fail.
- **The outline** comes from a short-lived link to the good photo, which the camera call returns. An old link is asked for again. Without a good photo, only the corners are drawn.
- **Offline.** The photo stays in the app's private folder, without its location, until the server has it. There is room for 50. Nothing is sent in the background: call `sendWaiting` when your app opens. The ready screens do not do this.
- **After 7 days, an unsent photo is deleted.** A closed app cannot delete, so then it happens when your app opens and reads `session.tracesight`. `photoStatus` says how many went, and the ready screen tells the person. It also deletes old photos of anyone else who used this phone; they are told if they come back.
- **Earlier checks.** `earlierChecks` says how often the same item did not pass before. The ready screen shows it before a person decides.
- **A person's decision** needs a token with `tracesight:review`. Taking photos needs `tracesight:capture`.
- **From the hand is experimental.** `Holding.HandHeld` (`.handHeld`) says "hold still" and locks focus only while the picture is right. A photo can look right and still need a retake.
- **Your own camera or screens.** Give `CheckFlow` (`CheckModel` in Swift) your own `CameraSource`.

**Not tried yet:** a real camera, a real phone, or a real inspection. The tests use drawn photos, and the mock server inspects nothing: the item id you send chooses the answer.

## Help Intelligence

1-line contextual help, 0-credit on-device walkthrough matching, and interactive spotlight overlays for Jetpack Compose, Android XML Views, and SwiftUI.

**Jetpack Compose** (`help-compose`):

```kotlin
TraceSourceHelpHost(siteKey = "ts_pk_…", walkthroughs = walkthroughs) {
    Button(
        onClick = ::clockIn,
        modifier = Modifier.traceSourceHelpTarget("btn_clock_in", label = "Clock in", section = "Today"),
    ) { Text("Clock in") }
}
```

**Android XML Views** (`help-xml`, no Compose dependency):

```kotlin
// Inside Activity.onCreate() after setContentView(...)
val help = TraceSourceHelp.attach(this, siteKey = "ts_pk_…", walkthroughs = walkthroughs)
// Tag views in XML with android:tag="ts:btn_clock_in" or R.id.tracesource_help_target_id
```

**SwiftUI** (`TraceSourceHelpUI`):

```swift
import TraceSourceHelpUI

MyContentView()
    .traceSourceHelpTarget("btn_clock_in", label: "Clock in", section: "Today")
    .traceSourceHelp(siteKey: "ts_pk_…", walkthroughs: walkthroughs)
```

- **Zero PII in screen context.** Only structural target IDs, sanitized labels (at most 64 chars, emails and phone numbers stripped), and optional section names leave the phone (capped at 40 targets). `HelpXmlTargetScanner` never reads `EditText` text or password fields.
- **0-credit local matching.** Registered walkthroughs and live screen targets are matched locally via BM25 first; the remote Embed Support API is called only when no local guide matches.
- **Shared phones.** Pass `session` on Android (clears automatically at `awaitSignOut`) or `sessionID` / `clearSession()` on iPhone so the next person never sees prior questions or answers.

## What is built on the server

None of these answers in production today. "Built, not released" means it works on a development branch. "Needs change" means similar logic exists on our server, but not at this address or for partners. "New" means not built.

| SDK call | API call | Server side |
|---|---|---|
| your token function | `POST /developer/end-user-tokens` | Built, not released |
| `shifts` | `GET /scheduling/me/shifts` | **Not built** (needs change) |
| `availability` | `GET /scheduling/me/availability` | **Not built** (needs change) |
| `markUnavailable` | `PUT /scheduling/me/availability/{date}` | **Not built** (needs change) |
| `clearUnavailable` | `DELETE /scheduling/me/availability/{date}` | **Not built** (needs change) |
| `requests` | `GET /scheduling/me/requests` | **Not built** (new) |
| `requestLeave` | `POST /scheduling/me/leave-requests` | **Not built** (new) |
| `withdrawRequest` | `DELETE /scheduling/me/requests/{requestId}` | **Not built** (new) |
| `swapOffers` | `GET /scheduling/me/swap-offers` | **Not built** (new) |
| `offerShift` | `POST /scheduling/me/swap-offers` | **Not built** (new) |
| `takeSwapOffer` | `POST /scheduling/me/swap-offers/{requestId}/take` | **Not built** (new) |
| `clockIn`, `sendWaitingClocks` | `POST /scheduling/me/clock-in` | **Not built** (new) |
| `clockOut`, `sendWaitingClocks` | `POST /scheduling/me/clock-out` | **Not built** (new) |
| `timeEntries`, `refreshClockStatus` | `GET /scheduling/me/time-entries` | **Not built** (new) |
| `tracesight.camera`, `outline` | `GET /tracesight/products/{productId}/camera` | **Not built** (new) |
| `tracesight.check`, `sendWaiting` | `POST /tracesight/uploads`, a `PUT` to the address it returns, then `POST /tracesight/products/{productId}/checks` | **Not built** (needs change) |
| `tracesight.read`, `photoOf` (`photo(of:)`) | `GET /tracesight/products/{productId}/checks/{checkId}` | **Not built** (needs change) |
| `tracesight.waitingForPerson` | `GET /tracesight/products/{productId}/checks?waiting=true` | **Not built** (needs change) |
| `tracesight.decide` | `POST /tracesight/products/{productId}/checks/{checkId}/decision` | **Not built** (new) |
| `help.ask` (remote fallback) | `POST /api/v1/embed/support/answer` | Built, not released |
| `help.submitReport` | `POST /api/v1/embed/support/report` | Built, not released |
| `help.recordFeedback` | `POST /api/v1/embed/support/feedback` | Built, not released |

`savedShifts`, `clockStatus`, `dismissRefusedClock`, `photoStatus`, `prepare`, `hint` (Android only), `deleteExpired`, `dismissExpired`, and local 0-credit walkthrough matching (`HelpWalkthroughMatcher`) read or change the phone only.

## Good to know

- **Offline.** `shifts` gives the saved copy when there is no connection, and says so with `isOfflineCopy`. Copies are kept apart per person, customer, and test or live. They are not encrypted by us; the phone's own app storage protects them.
- **Clocking offline.** The time is saved when the person taps, and sent later, once and in order. Nothing is sent in the background: call `sendWaitingClocks` when your app opens. The ready screen does this itself.
- **A clock time the server refuses** says why: `refusal` on the tap, `clockRefusal` for your own My shifts screen, or `fields` in the error of `clockIn`. The server refuses a time that is too old, 72 hours unless your customer chose something else.
- **A forgotten clock-out.** After 16 hours the entry has the status `NeedsCorrection`. The person is no longer at work, and your server sets the right times.
- **Signing out.** `signOut` deletes that person's copy, and a ready screen that is still open empties itself. **If clock times or photos were not sent, it does nothing** and answers `Waiting` with how many. Send them (`sendWaitingClocks`, `sendWaiting`) and call it again, or drop them with `signOut(deleteUnsent = true)`.
- **Shared phones.** Call `signOut` before the next person signs in, then give the screens the new session. The next person never sees or sends what the last one left.
- **Sending twice is safe.** Retries keep the same key. If you retry a leave request or swap yourself, pass the same `IdempotencyKey`.
- **Time zones.** A shift is shown in its site's time, and the screen says so when the phone is somewhere else.
- **Names.** The API sends your own ids for roles and sites. Give `ShiftNames` to show names.
- **Languages.** The screen's texts are English. On Android, override the `tracesource_…` strings; on iPhone, pass your own `MyShiftsTexts` or `TraceSightTexts`.
- **App privacy.** `PrivacyInfo.xcprivacy` is our best reading of what the SDK does. Check it before you send your app to Apple.

## Try it

```sh
./gradlew :mock-server:run             # http://127.0.0.1:8787
./gradlew :sample-android:installDebug # for an emulator
scripts/build-apple.sh                 # then open samples/ios/ShiftsSample.xcodeproj
```

The mock server reads [`scheduling.yaml`](openapi/scheduling.yaml) and [`tracesight.yaml`](openapi/tracesight.yaml), and refuses any request, or any answer of its own, that does not fit them. They are copies of the design. Replace them when the design changes, and run the tests.

The mock also plays your own server: the samples sign in there as Anna or Noor.

In the Checks tab the answers come in turn: pass, fail, a person must look, and a retake. An emulator or simulator sees a drawn box. To lose the connection, run `curl -X POST http://127.0.0.1:8787/mock/offline`, and `/mock/online` to get it back.

## Work on it

```sh
./gradlew check                   # tests, and the Kotlin API check
scripts/build-apple.sh            # the one Kotlin binary for Swift
scripts/test-swift.sh             # the Swift package, on this Mac, against the mock server
scripts/check-swift-api.sh        # the Swift API check
scripts/check-oldest-kotlin.sh    # an app on the oldest Kotlin we support
```

To try the SDK against the real API on this computer, build the Api repository and run `scripts/join-api/run.sh <Api folder>` with an empty, throwaway MongoDB and Redis. Keys, customers, tokens, limits and repeated calls are then the real ones. The staff calls are stand-ins until the Api has them.

The checks fail when the public API changes. If you meant it, run `./gradlew updateKotlinAbi` or `scripts/check-swift-api.sh --update` and commit the result. Add `-PsimulatorTests` to `check` to run the tests in an iPhone simulator too.

iPhone code ships as one binary, `TraceSourceKit`. Every product is in that same binary, so an app never carries the Kotlin runtime twice. It also holds a Mac part, used only for the tests above. Intel simulators are not supported.

The Swift API check reads the Mac build, so it does not see `TraceSightView` and `AVCameraSource`, which are only on iPhone.

## Dependencies

| Library | Why |
|---|---|
| Kotlin coroutines, serialization, datetime | Async calls, JSON, and days and time zones |
| Ktor client | One HTTP client. OkHttp on Android, Apple's own on iPhone |
| kotlinx-io | Files for the offline copy. Ktor already brings it |
| Compose Material 3, Lifecycle | Only in the ready Android screens |
| CameraX | Only in `tracesight-camera`, which `tracesight-ui` brings |
| ExifInterface | Only in `tracesight` on Android: which way up a photo is |

Only the mock server and tests use SnakeYAML, Robolectric and JUnit. The iPhone package has no dependencies beyond `TraceSourceKit`.
