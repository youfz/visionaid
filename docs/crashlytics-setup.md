# Firebase Crashlytics setup

The Android app ID is `com.you.visionaid`. Register that package in a Firebase project, enable Crashlytics, and download its `google-services.json` to `app/google-services.json`. The file must match the package name; no placeholder configuration is included in this repository.

Run `./gradlew.bat assembleDebug` (or `./gradlew assembleDebug` on macOS/Linux) after adding the file. Install the app on a device or emulator, trigger a deliberate test crash in a local debug build, reopen the app, and confirm the report appears in the Firebase Crashlytics console. Remove test-crash code before shipping.

The app uses `firebase-crashlytics-ndk` because the bundled EyeAlgo AARs include native code. Native crash reports can be captured, but readable third-party native stack frames require unstripped `.so` files from the EyeAlgo vendor. If those become available, configure `unstrippedNativeLibsDir` and enable `nativeSymbolUploadEnabled` for release builds, then run the `uploadCrashlyticsSymbolFileRelease` Gradle task for each release. See the [Firebase NDK guide](https://firebase.google.com/docs/crashlytics/android/get-started-ndk).

Crashlytics adds diagnostic data collection and internet access. Review the privacy policy and Google Play Data safety declaration before releasing a build with Crashlytics.
