# Document Portal — Build & Install Guide

This guide explains how to build, install, customize, and publish **Document Portal** (`com.testingsurya.docportal`) without needing prior Android development experience.

---

## (A) Build on GitHub Without Installing Anything (Recommended)

1. Push this project to a GitHub repository (from Google AI Studio: **Settings → GitHub → Create new repository**, or upload the ZIP to GitHub).
2. Open your repository on GitHub and click the **Actions** tab at the top.
3. Click **Build Android APK** in the left sidebar.
   - It starts automatically on every push to `main` or `master`.
   - You can also start it anytime by clicking **Run workflow → Run workflow**.
4. Wait 2–4 minutes for the spinning yellow circle to turn into a **green checkmark (✓)**.
5. Click the completed run, scroll down to **Artifacts**, and click **`DocumentPortal-apk`** to download `DocumentPortal-apk.zip`.
6. Unzip `DocumentPortal-apk.zip` to extract **`app-debug.apk`**.

---

## (B) Build in Android Studio (Windows / Mac / Linux)

1. Install **Android Studio** from [developer.android.com/studio](https://developer.android.com/studio).
2. Download this project as a ZIP (or clone from GitHub) and unzip it to a folder on your computer.
3. Open Android Studio → click **Open** → select the unzipped project folder.
4. Wait for **Gradle Sync** to finish (progress bar at the bottom right).
5. Ensure `debug.keystore` exists in the project root (if missing, open Android Studio's **Terminal** tab and run):
   - **Mac/Linux:** `base64 -d debug.keystore.base64 > debug.keystore`
   - **Windows (PowerShell):** `[IO.File]::WriteAllBytes("debug.keystore", [Convert]::FromBase64String((Get-Content debug.keystore.base64 -Raw)))`
6. In the top menu, click **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
7. When the notification appears in the bottom right, click **locate** to open `app/build/outputs/apk/debug/app-debug.apk`.

---

## (C) Install the APK on Your Android Phone

1. Copy **`app-debug.apk`** to your Android phone (via USB, Google Drive, email, or by downloading `DocumentPortal-apk.zip` directly on your phone and unzipping it in the **Files** app).
2. Tap **`app-debug.apk`** in your phone's **Files** app.
3. **Allow unknown sources:** If Android says *"For your security, your phone currently isn't allowed to install unknown apps from this source"*, tap **Settings**, turn ON **Allow from this source**, and tap Back.
4. **Google Play Protect warning:** Because this is a self-built APK not yet on the Play Store, Google Play Protect may show *"Unsafe app blocked"* or *"Unrecognized developer"*. Tap **More details → Install anyway**.
5. Tap **Open** once installation completes.

---

## (D) How to Change the URL, App Name, Colours, and Version Number

| Setting | File to Edit | What to Change |
| :--- | :--- | :--- |
| **Portal URL** | `app/src/main/res/values/strings.xml` | Edit `<string name="portal_url">https://testingsurya.freedev.app/docs/</string>` |
| **App Name** | `app/src/main/res/values/strings.xml` | Edit `<string name="app_name">Document Portal</string>` |
| **System Bar & Brand Colours** | `app/src/main/java/com/example/ui/theme/Color.kt` and `app/src/main/res/values/colors.xml` | Change `PortalBarLight` / `portal_bar_light` (`#4357C9`) and `PortalBarDark` / `portal_bar_dark` (`#0E1620`) |
| **App Icon Background** | `app/src/main/res/drawable/ic_launcher_background.xml` | Change `android:fillColor="#4357C9"` |
| **Version Number** | `app/build.gradle.kts` | Increment `versionCode` (integer, e.g., `1` → `2`) and update `versionName` (e.g., `"1.0"` → `"1.1"`) before every new release |

---

## (E) How to Make a Signed Release for Google Play Store

Google Play requires a signed **Android App Bundle (`.aab`)** and a **Google Play Console Developer Account** (one-time $25 fee from Google).

1. Open the project in **Android Studio**.
2. Click **Build → Generate Signed App Bundle or APK…**.
3. Select **Android App Bundle** (`.aab`) and click **Next**.
4. Under **Key store path**, click **Create new…**:
   - Choose a safe folder **outside** the project repository (never commit your upload keystore to GitHub!).
   - Enter a strong **Key store password**, set **Alias** to `upload`, enter a **Key password**, fill in at least one certificate field (such as your name or organization), and click **OK**.
   - **Important:** Back up this `.jks` keystore file and its passwords safely—you need the same key for all future Play Store updates.
5. Click **Next**, choose **release**, and click **Create**.
6. Locate the generated `app/release/app-release.aab` file.
7. Sign in to [Google Play Console](https://play.google.com/console), create a new app named **Document Portal**, complete the store listing, privacy policy, Data Safety, and content rating sections, upload `app-release.aab` to a Testing or Production track, and submit for review.
