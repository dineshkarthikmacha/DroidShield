# Local Android build, test and release

The cloud sandbox cannot reach `dl.google.com` / `maven.google.com`, so Android must be built locally.

## Prerequisites
Android Studio (Ladybug or newer), JDK 17, Android SDK Platform 36, and `android/app/google-services.json`
from **the same Firebase project** as the dashboard (`droidshield-59120`). That file is deliberately not committed.

## Build and test
```
git fetch origin && git checkout engineering/complete
cd android
./gradlew testDebugUnitTest            # includes CommandSigningTest
./gradlew assembleDebug                # app/build/outputs/apk/debug/
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
If Gradle reports compile errors, send me the first error block: this code has not been compiled yet.

## Signed release
Use the **same keystore as earlier releases** (signing continuity; otherwise Android refuses the update).
```
./gradlew assembleRelease bundleRelease \
  -PDROIDSHIELD_KEYSTORE_PATH=/abs/path/release.jks \
  -PDROIDSHIELD_KEYSTORE_PASSWORD=... -PDROIDSHIELD_KEY_ALIAS=... -PDROIDSHIELD_KEY_PASSWORD=...
```
Without those properties the release APK is unsigned. Version is now 0.3.0 (code 3).

## Backend (staging first)
```
cd backend/firebase/functions && npm ci && npm test && npm run build
firebase use <STAGING_PROJECT_ID>
firebase deploy --only firestore:rules,firestore:indexes,functions --project <STAGING_PROJECT_ID>
firebase functions:list --project <PROJECT>   # confirm issueRemoteCommand, enrollDeviceKey, claimRemoteCommand,
                                              # completeRemoteCommand, revokeDeviceKey, onCommandDocumentCreated
```
Deploy Functions before the new Android build runs, and use the matching rules: the new rules block client
command writes, so an old dashboard/app would stop working against them.

## Dashboard
```
cd dashboard && npm ci && npm test && npm run build && firebase deploy --only hosting --project <PROJECT>
```

## On-device acceptance (vivo i2202, Android 14)
Settings: allow Notifications, Location (Allow all the time), Camera; enable Device Admin; battery
"No restrictions"; i Manager > Autostart on. Then run `adb logcat -s DroidShieldCmd:*` and press each
dashboard button; the command row should go Queued -> Push sent -> Device accepted -> Executed on device (verified).
