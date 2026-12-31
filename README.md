# Trailmark billing client

The Android side of the billing code in *Android App Monetization Unblocked* by Sivavishnu R.: Chapters 1 to 5, and the test tools from Chapter 6. The book prints the parts that carry the ideas and marks the rest "Not shown". Here nothing is left out.

> The device asks, the server decides, Play is the ledger.

## Modules

| Module | What it holds | Chapters |
| --- | --- | --- |
| `entitlements-client` | What a user may access, the offline policy and cache, the wire types shared with the backend. Plain Kotlin | 1, 4, 5 |
| `billing` | The connection gate, product queries, the purchase launcher and event bus, the purchase pipeline, the sync and the WorkManager retry | 1 to 5 |
| `paywall` | The price sentence and the offer selector. No screens | 2, 4 |
| `app` | The Hilt wiring, the HTTP backend client, the encrypted store, the FCM service. No screens | 5 |

`billing/src/test/.../testing` has `FakeBillingGateway` and its scenario language (Chapter 6).

## Run the tests

You need JDK 17 or newer and the Android SDK with API 36. To open the project in Android Studio you need a version that supports Android Gradle plugin 9.5. On Windows, use `gradlew.bat`.

```sh
bash ./gradlew test
```

`VerifyPurchaseWorkerIntegrationTest` needs a device or an emulator:

```sh
bash ./gradlew :billing:connectedDebugAndroidTest
```

## Before you use it in an app

- `AppBillingModule` has a placeholder URL and a session that is never signed in. Until you bind your own, every backend call is "no answer" and nothing is granted.
- The app needs your own `applicationId`, products (`PurchaseCatalog`) and, for push, a Firebase project.
- The backend it talks to is [trailmark-day1-backend](https://github.com/siva-reference/trailmark-day1-backend).
- Unit tests use fakes. Buy with a license tester on a test track before you ship.

## What differs from the printed listings

- **Core library desugaring is on.** The code uses `java.time`, which needs API 26, and `minSdk` is 24.
- **`PurchaseLauncher` releases its guard if the launch is cancelled**, for example when the paywall closes before Play's sheet opens.
- **`SyncReport` carries the failures**, and `complete` is derived from them.
- **The test `Lifecycle` objects implement `currentState`**, which is abstract.
- **A small `android.text.TextUtils` for JVM tests**, because `Purchase.getOrderId()` calls it.
- **No JDK toolchain.** The build uses the JDK that runs Gradle and targets Java 17.
