# Chit Chat Native Android

This is the separate, fully native Android app. Its screens are built with Kotlin and Jetpack Compose. It does not load the website in a WebView.

The existing web app and Capacitor build remain untouched while native features are migrated.

## Current stage

- Native Compose login screen.
- Existing username convention is preserved: `username@users.chitchat.invalid`.
- Sign in first, then create a new account if the username is not registered.
- Auth session tokens are stored with Android EncryptedSharedPreferences.
- Profile lookup and first-profile creation use the existing Supabase tables.
- Native inbox reads the existing conversation memberships.
- Chats, Search and Profile navigation shell.

The message screen, sending, realtime, friend search, requests, stories, media, reactions, group creation and profile editing are not migrated yet. This is an early development build, not a replacement for the current 0.1.0 app.

## Build

Open this folder in Android Studio, or run:

```bash
gradle assembleDebug
```

The GitHub Actions workflow **Native Android Compose build** also builds a debug APK on pushes to the `native-android-compose` branch.

The app uses the existing Supabase project. The URL and publishable key are public client configuration, not service-role credentials. They can be supplied as the GitHub Actions secrets `CHITCHAT_SUPABASE_URL` and `CHITCHAT_SUPABASE_PUBLISHABLE_KEY`; local builds use the current project's public values as fallback.
