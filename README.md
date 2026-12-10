<p align="center">
  <img src="logo.png" alt="ACCEND logo" width="180" />
</p>

<h1 align="center">ACCEND</h1>

<p align="center">
  <strong>A tactical daily discipline system for physical, mental, and financial growth — now cloud-synchronized.</strong>
</p>

<p align="center">
  <a href="../../releases"><img src="https://img.shields.io/github/v/release/elias-veyne/ACCEND?style=flat-square&color=7C5CFC&label=release" alt="Latest release" /></a>
  <a href="../../actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/elias-veyne/ACCEND/build.yml?branch=main&style=flat-square&label=build" alt="Build status" /></a>
  <img src="https://img.shields.io/badge/platform-Android-green?style=flat-square" alt="Platform: Android" />
  <img src="https://img.shields.io/badge/license-Proprietary-lightgrey?style=flat-square" alt="License" />
</p>

---

## What is ACCEND?

ACCEND is my time pass projects 😑, it was made for me to track my stuffs and March Towards ma goals. sure you can try it.

 Features
ACCEND will have rolling releases if I want. meaning new features will be added surely sooner or later, but core features are " Download the app and get to know!!"


## Tech stack

| Layer | Technology |
| --- | --- |
| Language | Kotlin |
| UI | Jetpack Compose + Material 3 |
| Local storage | Room |
| Backend | Firebase Auth, Cloud Firestore, Cloud Messaging (Firebase BoM) |
| Auth UI | Android Credential Manager + Google Identity |
| Async | Kotlin Coroutines + Flow |
| Build | Gradle (Kotlin DSL), Android Gradle Plugin |
| Distribution | GitHub Actions → GitHub Releases |

## Firebase configuration

`app/google-services.json` is committed so builds are reproducible. It belongs to the
`accend-4ec40` Firebase project and contains the `com.accend.app` Android client plus the web
OAuth client used by Google Sign-In (`default_web_client_id`).

## Download the APK

The latest Android APK is published on the **[Releases](../../releases)** tab:

1. Open **[Releases](../../releases)** and select the newest version (for example `v1.1.6`).
2. Under **Assets**, download `ACCEND-v<version>.apk`.
3. Transfer it to your Android device and open the file.
4. When prompted, allow installation from this source (Android blocks unknown sources by
   default), then install and launch ACCEND.

Requirements: JDK 17 and Android SDK 35.

```bash
git clone https://github.com/elias-veyne/ACCEND.git
cd ACCEND
./gradlew assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`.

## Project structure

```
app/src/main/java/com/accend/app/
  data/cloud/      Firebase Auth, Firestore sync, leaderboard, FCM token, account deletion
  data/db/         Room database, entities and DAOs
  data/repo/       Local repositories (push to Firestore after every write)
  domain/          Scores, streaks, progression calculations
  ui/              Compose screens (Home, Daily Work, Analysis, Money,
                   Leaderboard, Settings, Sign-In)
  work/            Local reminders + Firebase Messaging service
app/google-services.json                Firebase configuration
.github/workflows/build.yml             Build + release automation
gradle/libs.versions.toml               Centralised dependency versions
```

---

Built with intent. StaySharp. Keep ACCENDing.
