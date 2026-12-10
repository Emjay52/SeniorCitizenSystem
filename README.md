# Senior Citizen Financial Beneficiary System

Android app (Kotlin, Material Design 3 UI, Retrofit) + **Node.js & Firebase Cloud Firestore REST API Backend**.
Min SDK 21, Target SDK 29, Compile SDK 29.

## Requirements
- **Android Studio** with Android SDK Platform 29
- **JDK 11** for Gradle (Settings > Build Tools > Gradle > Gradle JDK)
- **Node.js 16+** and npm
- **Firebase Project** with Cloud Firestore enabled

---

## 1. Firebase Backend Setup (Node.js + Cloud Firestore)

1. Open a terminal in the `backend/` folder:
   ```bash
   cd backend
   npm install
   ```

2. Place your Firebase Service Account JSON file in `backend/serviceAccountKey.json`:
   - Go to **Firebase Console** > **Project Settings** > **Service accounts**.
   - Click **Generate new private key** and download the JSON file.
   - Save it as `serviceAccountKey.json` inside the `backend` directory (or copy `serviceAccountKey.sample.json`).

3. Initialize the database with default admin accounts and Philippine discount reference categories:
   ```bash
   npm run seed
   ```

4. Start the Node.js API server:
   ```bash
   npm start
   ```
   The server will start listening on `http://localhost:3000` (or `http://10.0.2.2:3000` for the Android Emulator).

---

## 2. Android Studio Setup

1. Open the `android` folder in Android Studio.
2. The debug build configuration in `app/build.gradle` points to `http://10.0.2.2:3000/` (local Node.js server via Android Emulator).
3. If testing on a physical device over Wi-Fi, change `BASE_URL` in `android/app/build.gradle` to `http://<YOUR-PC-IP>:3000/`.
4. Build and run the app.

---

## Default Credentials
- **Admin Username:** `admin`
- **Admin Password:** `Admin1234`

---

## Key Features & Workflow
- **Senior Registration:** Registrations start in `PENDING` status until verified by an Administrator.
- **Workflow:** `PENDING` ➔ `UNDER_VERIFICATION` ➔ `APPROVED` / `REJECTED` ➔ `RELEASED`.
- **Material 3 UI:** Professional color palette, card layouts with status chip badges (Green for `APPROVED`, Amber for `PENDING`, Red for `REJECTED`, Blue for `RELEASED`), outlined inputs, and dynamic drawer header.
![img.png](img.png)