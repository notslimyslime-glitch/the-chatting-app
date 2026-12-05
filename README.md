# Chit Chat

A responsive chat app with a dark, calm interface. Supabase handles accounts, profiles, conversations, realtime delivery and private media uploads. The Android app adds private on-device message and media storage.

## Android app

The Android wrapper uses Capacitor 8.

- App ID: `app.chitchat.mobile`
- Version: `0.1.0`
- Messages are cached in a private on-device SQLite database.
- Opened photos and videos can be cached in the app's private files for later offline viewing.
- Photos and videos can be saved to the device's ChitChat gallery album.
- Supabase remains the delivery and synchronization service. Local caching does not, by itself, delete server messages.

### Build a release APK

The GitHub Actions workflow at **Actions → Android release APK** builds a signed release APK.

1. Run the workflow manually, or push a version tag beginning with `v`.
2. Download the `ChitChat-0.1.0-Android-Release` artifact from the completed run.
3. Install `ChitChat-0.1.0.apk` on Android.
4. Keep `chitchat-release.jks` and `keystore-password.txt` somewhere private and safe. They are needed to sign future updates with the same app identity. Do not share them publicly.

The first workflow run creates a signing key for this initial release. For later releases, store that key and password as private GitHub Actions secrets and update the workflow to reuse them before publishing an update.

### Local build

```bash
npm install
npm run build
npx cap add android
npx cap sync android
cd android
./gradlew assembleRelease
```

For a production update, reuse the original signing key. Never generate a new key for an update to an already-installed release.

## Web deployment

The current static site can continue to be served from the repository root. For a built deployment, run `npm run build` and serve the `dist` directory.

## Supabase

The frontend uses the project's public publishable key in `app.js`. Never add a service-role key or other secret to this repository.

Supabase stores account/profile data, conversations, message delivery records, realtime state and private uploaded media. The app is not end-to-end encrypted. Local caching is not a server-retention policy: messages remain on Supabase until a separate, safe delivery/retention policy is implemented.

## Android 0.1.0 work in progress

The Android wrapper is configured with Capacitor 8. On Android, message history is cached in a private SQLite database. Media opened in chat can be cached in the app's private files, and the full-screen media viewer includes a native Save action that writes to a ChitChat gallery album.

To build the web assets, run `npm install` and `npm run build`. The Android release workflow is available under GitHub Actions as **Android release APK**. It creates a signed release APK for version 0.1.0. For a persistent signing identity, configure the private GitHub Actions secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD`. If those secrets are not configured, the workflow uses a temporary signing key, so later updates will require reinstalling the app.

Important: local caching does not automatically delete messages from Supabase. Server-side message cleanup must wait until delivery acknowledgements and complete local history sync are implemented, otherwise an offline recipient could lose messages.
