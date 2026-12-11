# Firebase Setup Guide (₹0 Free Quota Compatible)

## 1. Create Firebase Project
1. Open the Firebase Console and create a project named `droidshield` (Spark free plan).
2. Enable **Authentication** > Sign-in method > **Email/Password**.
3. Create **Cloud Firestore** in production mode and deploy `backend/firebase/firestore.rules` and `firestore.indexes.json`.
4. Enable **Firebase Storage** and deploy `backend/firebase/storage.rules`.

## 2. Connect Android App
1. In Firebase Console > Project Settings > Add App > **Android**.
2. Package name: `com.droidshield.app`.
3. Download `google-services.json` and place it at `android/app/google-services.json` (gitignored).
4. Rebuild the APK (`.\gradlew.bat assembleDebug`). The Gradle build automatically detects `google-services.json` and applies the Google Services plugin.

## 3. Connect Owner Web Dashboard
1. In Firebase Console > Project Settings > Add App > **Web**.
2. Copy `dashboard/.env.example` to `dashboard/.env` (gitignored).
3. Fill in the `VITE_FIREBASE_*` values.
4. Run `npm run dev` or `npm run build` inside `dashboard/`.

## 4. Deploy Website & Cloud OTA Updates (₹0 Spark Plan)
1. Build the dashboard (`cd dashboard && npm run build`).
2. Optionally copy your built APK to `dashboard/dist/updates/DroidShield-latest.apk` and publish `dashboard/dist/updates/version.json` with its `versionCode`, `versionName`, HTTPS `apkUrl`, and `sha256`.
3. Deploy via Firebase Hosting (`firebase deploy --only hosting,firestore:rules,firestore:indexes,storage`).
4. In the DroidShield Android app (**Settings → Cloud OTA Updates & App Info**), enter `https://<your-project-id>.web.app/updates/version.json` to check, verify SHA-256, and install future updates over the cloud without USB.

*(Optional: Cloud Functions require upgrading the project to Blaze pay-as-you-go billing while staying within free monthly quotas; email SMTP secrets are configured via environment secrets, never committed to git.)*
