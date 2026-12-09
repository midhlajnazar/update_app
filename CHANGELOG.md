## 0.1.0

- **Breaking:** requires Flutter 3.44.0 or newer. The Android module no longer applies `kotlin-android` itself
  (Flutter 3.44+ applies it, or AGP 9 built-in Kotlin compiles it), matching the Flutter 3.50 plugin template.
- Android build: AGP 9.3.1 / Kotlin 2.4.20 for standalone builds, `kotlinOptions` replaced by `kotlin { compilerOptions }`.
- Fixed: `performImmediateUpdate()` and `startFlexibleUpdate()` never completed on Android. `startUpdateFlow` reports the
  user's choice through its Task, not `onActivityResult`; the result is now read from the Task (success, `USER_DENIED_UPDATE`,
  `IN_APP_UPDATE_FAILED`).
- Fixed: each `checkForUpdate()` registered the activity-result listener and the lifecycle callbacks again, so a resumed
  immediate update could start several times. Callbacks are now registered once per activity and removed on detach.
- Fixed: each `startFlexibleUpdate()` added a new install-state listener; one listener now serves both the event stream and
  the pending flexible update.
- iOS podspec version aligned with the package version; `flutter_lints` 6.

## 0.0.5

- Fixed Android build failure caused by a stray `package android` line at the top of `android/build.gradle` (present since 0.0.3).

## 0.0.4

- Added Swift Package Manager support for iOS (`ios/update_application/Package.swift`); CocoaPods remains supported.
- Moved iOS sources to `ios/update_application/Sources/update_application/` and updated the podspec accordingly.
- **Breaking:** raised the minimum iOS deployment target from 12.0 to 15.0 (plugin and example app).
- Enabled the iOS privacy manifest (`PrivacyInfo.xcprivacy`) as a bundled resource for both SPM and CocoaPods.

## 0.0.3

- Upgraded Android build configuration to Java 17 (`sourceCompatibility` and `targetCompatibility`).
- Bumped minimum Flutter SDK constraint to `>=3.16.0`.
- Fixed Android plugin `AppUpdateManager` initialization and event listener registration bug.

## 0.0.2

- Minor updates and code formating.


## 0.0.1

- Initial release with Android and iOS update support.
