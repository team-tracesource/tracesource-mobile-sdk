# TraceSource mobile SDK

Staff schedules inside your own Android or iPhone app.

**Version 0.1.0, not published. The API behind it can give out tokens, but that is not released, and no staff call is built yet. Until then, use the mock server in this repository.**

| Module | What it does | Android | iPhone |
|---|---|---|---|
| Core | Tokens, calls, retries, errors, offline copy | `core` | `TraceSourceCore` |
| Scheduling | Shifts, days off, leave, swaps, clock in and out | `scheduling` | `TraceSourceScheduling` |
| Scheduling UI | A ready My shifts screen. Optional. | `scheduling-ui` | `TraceSourceSchedulingUI` |

It needs Android 7 (API 24) or iOS 15. The logic is written once, in Kotlin. Swift apps get normal `async` functions and Swift errors.

## Keys and tokens

**Never put a `ts_sk_…` server key in an app.** Your app asks your own server, your server asks TraceSource for a 15-minute token for the person who is signed in, and your app hands that token to the SDK. Your server must decide who the person is from its own sign-in, never from what the phone says.

The SDK keeps the token in memory, asks for a new one when needed, and refuses a token made for someone else.

## Android

```kotlin
// Make one for the whole app and keep it.
val sdk = TraceSource(
    context,
    TraceSourceConfig("https://api.example.com/api/v1", DataMode.Test),
) { person -> myServer.traceSourceToken(person) } // returns EndUserToken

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
let sdk = try TraceSource(baseURL: "https://api.example.com/api/v1", mode: .test) { person in
    try await myServer.traceSourceToken(for: person) // returns EndUserToken
}
let session = try sdk.session(for: Person(customerID: "hotel-12", userID: "emp-101"))

// The ready screen
MyShiftsView(scheduling: session.scheduling, names: names)

// Or your own
let list = try await session.scheduling.shifts(from: from, to: to)
```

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

`savedShifts`, `clockStatus` and `dismissRefusedClock` read or change the phone only.

## Good to know

- **Offline.** `shifts` gives the saved copy when there is no connection, and says so with `isOfflineCopy`. Copies are kept apart per person, customer, and test or live. They are not encrypted by us; the phone's own app storage protects them.
- **Clocking offline.** The time is saved when the person taps, and sent later, once and in order. Nothing is sent in the background: call `sendWaitingClocks` when your app opens. The ready screen does this itself.
- **Signing out.** `signOut` deletes that person's copy, **including clock times that were not sent**. Call `sendWaitingClocks` first and check `clockStatus`.
- **Sending twice is safe.** Retries keep the same key. If you retry a leave request or swap yourself, pass the same `IdempotencyKey`.
- **Time zones.** A shift is shown in its site's time, and the screen says so when the phone is somewhere else.
- **Names.** The API sends your own ids for roles and sites. Give `ShiftNames` to show names.
- **Languages.** The screen's texts are English. On Android, override the `tracesource_…` strings; on iPhone, pass your own `MyShiftsTexts`.
- **App privacy.** `PrivacyInfo.xcprivacy` is our best reading of what the SDK does. Check it before you send your app to Apple.

## Try it

```sh
./gradlew :mock-server:run             # http://127.0.0.1:8787
./gradlew :sample-android:installDebug # for an emulator
scripts/build-apple.sh                 # then open samples/ios/ShiftsSample.xcodeproj
```

The mock server reads [`openapi/scheduling.yaml`](openapi/scheduling.yaml) and refuses any request, or any answer of its own, that does not fit the file. That file is a copy of the design. Replace it when the design changes, and run the tests.

## Work on it

```sh
./gradlew check                   # tests, and the Kotlin API check
scripts/build-apple.sh            # the one Kotlin binary for Swift
scripts/test-swift.sh             # the Swift package, on this Mac, against the mock server
scripts/check-swift-api.sh        # the Swift API check
```

To try the SDK against the real API on this computer, build the Api repository and run `scripts/join-api/run.sh <Api folder>` with an empty, throwaway MongoDB and Redis. Keys, customers, tokens, limits and repeated calls are then the real ones. The staff calls are stand-ins until the Api has them.

The checks fail when the public API changes. If you meant it, run `./gradlew updateKotlinAbi` or `scripts/check-swift-api.sh --update` and commit the result. Add `-PsimulatorTests` to `check` to run the tests in an iPhone simulator too.

iPhone code ships as one binary, `TraceSourceKit`. A later product joins that same binary, so an app never carries the Kotlin runtime twice. It also holds a Mac part, used only for the tests above. Intel simulators are not supported.

## Dependencies

| Library | Why |
|---|---|
| Kotlin coroutines, serialization, datetime | Async calls, JSON, and days and time zones |
| Ktor client | One HTTP client. OkHttp on Android, Apple's own on iPhone |
| kotlinx-io | Files for the offline copy. Ktor already brings it |
| Compose Material 3, Lifecycle | Only in `scheduling-ui` |

Only the mock server and tests use SnakeYAML, Robolectric and JUnit. The iPhone package has no dependencies beyond `TraceSourceKit`.
