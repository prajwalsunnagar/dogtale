# 🐶 Dogtale

### Your private, local-first Android automation agent

Dogtale is a personal Android agent that monitors explicitly permitted device events, builds local context, and aims to help manage everyday communication.

**Private project. Java. Android. Local-first. No cloud AI or backend planned.**

> Dogtale v1 is an event-detection foundation. It does not generate or send replies.

## v1.0 scope

- [x] Java Android application skeleton
- [x] Notification listener service declaration
- [x] WhatsApp and WhatsApp Business notification filtering
- [x] Local SQLite event storage
- [x] Minimal permission onboarding screen
- [ ] Device build and runtime verification
- [ ] Notification event testing on a physical device
- [ ] Missed-call detection

The first milestone deliberately records events only. AI and automated messaging are out of scope until detection, privacy, and safety are verified.

## Current implementation

| Area | Implementation |
|---|---|
| Language | Java 17 |
| Android Gradle Plugin | 8.7.3 |
| Compile SDK | 35 |
| Minimum SDK | 26 (Android 8.0) |
| Package | `com.dogtale.agent` |
| Notification access | Android `NotificationListenerService` |
| Local storage | SQLite via `SQLiteOpenHelper` |
| Cloud/backend | None |

## Project structure

```text
Dogtale/
├── settings.gradle
├── build.gradle
├── gradle.properties
└── app/
    ├── build.gradle
    └── src/main/
        ├── AndroidManifest.xml
        └── java/com/dogtale/agent/
            ├── MainActivity.java
            ├── listeners/
            │   └── NotificationMonitor.java
            └── storage/
                └── LocalDatabase.java
```

## Build and run

1. Clone the repository and open the project root in Android Studio.
2. Use JDK 17 and install Android SDK Platform 35.
3. Let Android Studio sync the Gradle project.
4. Build and install the `app` configuration on an Android 8.0+ device.
5. Open Dogtale and tap **Enable notification access**.
6. Enable Dogtale in Android's Notification Access settings.
7. Send a test WhatsApp message to the device and inspect Logcat using the tag `Dogtale`.

This repository currently does not include a Gradle wrapper. Android Studio can import the Gradle project; alternatively, generate a wrapper locally with a compatible Gradle installation.

## What v1 does

`NotificationMonitor` receives posted notifications and filters for these package IDs:

- `com.whatsapp`
- `com.whatsapp.w4b` (WhatsApp Business)

When a notification contains usable title or text content, Dogtale stores the package name, title, message text, and notification timestamp in the app's private SQLite database.

Logcat records only that a WhatsApp notification was detected; it does not print the message contents.

## Permissions and privacy

The user must explicitly enable Android Notification Access in system settings. Android controls which notifications and fields are exposed; some notification content may be unavailable or redacted.

Notification text can contain sensitive personal information. In this initial implementation it is stored in the app's private database without encryption. Use test data until an encryption and retention policy is implemented. Uninstalling the app or clearing its data removes the app-private database.

Dogtale does not access WhatsApp's private database, read full Google Search history, or bypass Android permission boundaries.

## Architecture direction

Planned modules as the project grows:

- `listeners/`: permitted Android event sources
- `intelligence/`: context assembly and on-device inference
- `automation/`: policy checks and approved actions
- `storage/`: local persistence

Planned components include call-event detection, app-usage context, a context engine, a local AI runtime, reply generation, and a safety engine. These are not implemented yet.

### Query engine design

For the WhatsApp Manager branch, the question-answering direction is a hybrid local query engine: understand intent and constraints once, answer searchable/countable/groupable questions with reusable SQLite operations, and reserve the on-device LLM for semantic interpretation and grounded summaries.

See **[Query Engine Architecture](docs/QUERY_ENGINE_ARCHITECTURE.md)** for the decision, pipeline, initial intent catalogue, fallback rules, implementation phases, and acceptance tests.

## Safety principles

- Detection before automation.
- No invented claims about location, activity, or availability.
- No automatic replies when context is incomplete or uncertain.
- Never expose OTPs, passwords, financial details, or sensitive personal data.
- Apply contact allowlists, rate limits, duplicate prevention, and audit logging before enabling any response action.
- The safety layer must be able to block the AI-generated response.

WhatsApp does not provide unrestricted official access to personal-account messaging. Any future response workflow must use a supported, permitted mechanism and be validated on-device. No unofficial bypass is assumed.

## Roadmap

### v1 — Event detection
- [x] Android project skeleton
- [x] Notification listener
- [x] WhatsApp notification filtering
- [x] Local SQLite persistence
- [ ] Build and test on a real device
- [ ] Missed-call event detection
- [ ] Event inspection and retention controls

### v1.1 — Context foundation
- [ ] App usage access, opt-in
- [ ] Context aggregation and freshness
- [ ] Local data retention controls

### v1.2 — Local intelligence
- [ ] Select a compatible on-device model/runtime
- [ ] Implement context-aware reply suggestions
- [ ] Evaluate quality, latency, and battery use

### v2 — Carefully controlled automation
- [ ] Safety policy engine
- [ ] Contact allowlists and rate limits
- [ ] Supported response-delivery evaluation
- [ ] Explicit enable/disable controls and action history

## Android platform notes

Android may restrict background execution, and device manufacturers may apply additional battery-management rules. Notification access is user-controlled and can be revoked at any time. Behavior must be tested on the target Android versions and devices.

## Disclaimer

Dogtale is an experimental personal project. It is not affiliated with or endorsed by WhatsApp. Features are subject to Android platform capabilities, user permissions, and third-party application policies.

---

**Dogtale — Private intelligence. Local control. Smarter automation.** 🐶
