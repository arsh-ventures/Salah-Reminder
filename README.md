<p align="center"><img src="docs/icon.png" width="110" alt="Salah Reminder icon"></p>

<h1 align="center">Salah Reminder</h1>

<p align="center">
Hear the azaan at your own masjid's times. Track your five daily prayers.<br>
Free. No ads. No account. Works without internet.
</p>

<p align="center">
<a href="https://github.com/arsh-ventures/Salah-Reminder/raw/main/download/SalahReminder.apk"><b>⬇️ Download the app (APK, 6 MB)</b></a><br>
Version 1.4.1, for Android 7.0 or newer
</p>

## How the app looks

| Azaan times | Prayer tracker | Insights |
|:---:|:---:|:---:|
| <img src="screenshots/02-azaan-times.png" width="240" alt="Azaan tab with the next prayer and the five prayer times"> | <img src="screenshots/03-tracker.png" width="240" alt="Tracker tab with the on-time rate and today's prayers"> | <img src="screenshots/04-insights.png" width="240" alt="Insights about the logged prayers"> |

| Azaan notification | 30-minute question | Qibla |
|:---:|:---:|:---:|
| <img src="screenshots/05-azaan-notification.png" width="240" alt="Azaan notification with a Silence button"> | <img src="screenshots/06-tracker-question.png" width="240" alt="Notification that asks if you prayed"> | <img src="screenshots/07-qibla.png" width="240" alt="Qibla compass"> |

| Welcome | Settings | Dark theme |
|:---:|:---:|:---:|
| <img src="screenshots/01-welcome.png" width="240" alt="Welcome screen"> | <img src="screenshots/08-settings.png" width="240" alt="Settings tab"> | <img src="screenshots/09-dark-theme.png" width="240" alt="Azaan tab in the dark theme"> |

The prayer records in these photos are sample data. All photos are in the [screenshots](screenshots) folder.

## What each feature does

| Feature | What it means for you |
|---|---|
| **Your own azaan times** | You type the times of your local masjid. The app does not calculate them. |
| **Full azaan** | The whole azaan plays at each prayer time, also when the app is closed. You can choose from 17 reciters. |
| **Easy to stop** | Tap **Silence** or press a volume button. |
| **Respects your phone** | On vibrate or mute there is no sound. The phone vibrates and shows a notification. |
| **30-minute question** | 30 minutes after each azaan, the app asks if you prayed. Answer with one tap: **On Time** or **Late/Qaza**. |
| **Prayer tracker** | See your on-time rate for the day, week, month or year. You can also correct past days in the calendar. |
| **Insights** | See which prayer and which day of the week need more care. |
| **Exempt Mode** | For sisters during their period. It pauses the tracker and protects the on-time rate. |
| **Qibla compass** | Shows the direction of the Kaaba from where you are. |
| **Nearby masjids** | Opens Google Maps with the masjids near you. |
| **Backup** | Saves your prayer times and records in one file. Import the file on a new phone. |
| **27 languages** | English, Arabic, Urdu, Hindi, Bengali, Indonesian, Turkish, French and more. |
| **Light and dark theme** | Choose one, or follow the phone. |

## How to install

1. On your phone, tap the **Download the app** link above.
2. Open the downloaded file.
3. If Android asks, allow your browser to install apps. Android asks this for every app that is not from the Play Store.
4. Tap **Install**, then open the app.

## How to use it

1. **Allow notifications.** Without them, you will not see the azaan or the tracker question.
2. **Set your times.** In the **Azaan** tab, tap each prayer and set your masjid's time. Until you do this, the azaan rings at the example times.
3. **Test it.** In **Settings**, tap **Test Azaan**.
4. **Answer the question** 30 minutes after each azaan. Your record grows by itself.
5. **Make a backup** from time to time, in **Settings**. If you delete the app without a backup, your records are lost.

## If the azaan does not ring

- Check that the phone is not on vibrate or mute.
- In **Settings → Background & Battery**, turn off battery optimization.
- On Xiaomi, Oppo, Vivo, Realme, OnePlus, Huawei and Honor phones, also tap **Allow Autostart**.
- If you used **Force stop** on the app, open it once. Android blocks all alarms until you do.
- If the app shows a warning at the top of the **Azaan** tab, tap its button.

## Privacy

- The app has no internet permission, so it cannot send your data anywhere by itself.
- Your times and prayer records stay on your phone. They leave it only if you share a backup file.
- Location is used for the Qibla and for nearby masjids. You can use the azaan and the tracker without it.
- If you tap nearby masjids, Google Maps opens, and Google's privacy rules apply there.

## For developers

Kotlin and Jetpack Compose. Android 7.0 (API 24) and newer.

1. Open this folder in Android Studio.
2. Create a debug key once:
   ```bash
   keytool -genkeypair -keystore debug.keystore -storepass android -keypass android -alias androiddebugkey -keyalg RSA -validity 10000 -dname "CN=Android Debug"
   ```
3. Run the app, or build it with `gradle assembleDebug`. Run the tests with `gradle testDebugUnitTest`.

Each language has its own file in `app/src/main/java/com/example/ui/i18n/`. A language with a missing text does not compile. Corrections from native speakers are welcome.

## License

The code is free to use under the [MIT License](LICENSE).

The azaan recordings are **not** part of the MIT License. They come from [PrayTimes.org](https://praytimes.org/docs/adhan) and belong to their reciters or publishers.
