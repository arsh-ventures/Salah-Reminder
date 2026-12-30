# Salah Reminder

Custom azaan times, a check-in 30 minutes after each azaan, Qibla compass and nearby masjids.
All data stays on the phone.

## Build

1. Open this folder in Android Studio.
2. Create the debug key once, if `debug.keystore` is missing:
   `keytool -genkeypair -keystore debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -validity 10000 -dname "CN=Android Debug"`
3. Run the app, or build the APK with `gradle assembleDebug`.

Keep the key file. Android accepts an update only when it is signed with the same key.

The app ID is `com.almy.salahreminder`. It cannot change after the app is on Google Play.

## Texts

Every language has its own file in `app/src/main/java/com/example/ui/i18n/`.
A language with a missing text does not compile.
