# MIM ERP mobile app

A thin native shell (Capacitor) around the live site at **https://mimerpbd.com**. There is no
separate UI to maintain here — whatever is deployed to the web app shows up in the mobile app
immediately, same login, same data, same permissions. This just gives it an app icon, a splash
screen and native install/update behaviour.

App id: `com.mimerpbd.app` · App name: `MIM ERP`

## Requirements

- Node.js 18+ and npm (already used to generate this project)
- Android: Android Studio (Hedgehog or newer) with an Android SDK install
- iOS: a Mac with Xcode + CocoaPods (`sudo gem install cocoapods`) — **cannot be built or added on Windows**

## Android — build an APK

```bash
cd mobile
npm install
npx cap sync android
```

Then either:
- Open `mobile/android` in Android Studio → Build → Build Bundle(s) / APK(s) → Build APK(s), or
- From the command line (needs Android SDK + `ANDROID_HOME` set):
  ```bash
  cd mobile/android
  ./gradlew assembleDebug      # unsigned debug APK, for testing on a device
  ./gradlew bundleRelease      # signed release AAB, for the Play Store (needs a signing key first)
  ```

The debug APK lands at `android/app/build/outputs/apk/debug/app-debug.apk` — copy it to a phone and
install it (enable "Install unknown apps" for the file manager you use).

## iOS — build on a Mac

This repo has no `mobile/ios` folder yet (it requires CocoaPods, which only runs on macOS/Linux).
On a Mac, from this `mobile/` folder:

```bash
npm install
npx cap add ios
npx cap sync ios
npx cap open ios
```

Then build/run from Xcode as usual. Needs an Apple Developer account to install on a real device
or submit to the App Store.

## Changing where the app points

`capacitor.config.ts` → `server.url`. It's hard-coded to the production domain
(`https://mimerpbd.com`) so the shipped app always talks to production. To test against a local
dev server instead, temporarily change it to your machine's LAN IP (not `localhost` — the phone/
emulator can't resolve that), e.g. `http://192.168.1.50:3004`, and set `androidScheme: 'http'`
plus `cleartext: true` under `android` — then `npx cap sync android` and rebuild. Revert before
shipping.

## App icon / splash screen

Currently using Capacitor's default placeholder icon and a brand-blue (`#1d4f91`) splash screen
with no logo. To use the real MIM ERP logo:

1. Drop a 1024×1024 `icon.png` (and optionally a 2732×2732 `splash.png`) into `mobile/resources/`.
2. `npm install -D @capacitor/assets`
3. `npx capacitor-assets generate`
4. `npx cap sync android`

## Notes

- No build changes are needed on the backend or frontend for this — the app just opens the same
  site in a native WebView, so CORS, cookies and auth all behave exactly as in a mobile browser.
- Content updates (new pages, bug fixes) ship instantly to installed apps with no app-store
  review, since they're just the live website. Only native-level changes (app icon, permissions,
  splash screen, plugin additions) need a new build + reinstall.
