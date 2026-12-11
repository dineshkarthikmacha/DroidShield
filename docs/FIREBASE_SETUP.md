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

## 4. Deploy Rules & Optional Cloud Functions
```powershell
cd backend/firebase
cp .firebaserc.example .firebaserc   # set your project ID
firebase deploy --only firestore:rules,firestore:indexes,storage
```
*(Optional: Cloud Functions require upgrading the project to Blaze pay-as-you-go billing while staying within free monthly quotas; email SMTP secrets are configured via environment secrets, never committed to git.)*
