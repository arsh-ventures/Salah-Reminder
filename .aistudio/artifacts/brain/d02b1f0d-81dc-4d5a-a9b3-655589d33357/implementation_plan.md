# Salah Reminder — Implementation Plan

## 1. Default App Preferences (English, 12-Hour Format, Light Theme)
- Update `UserSettings` and `AppPreferencesRepository.loadSettings()` so that fresh installs default to:
  - **Language**: `"English"`
  - **Time Format**: `12-Hour Format` (`use24HourFormat = false`)
  - **Theme Mode**: `Light Cream` (`AppThemeMode.LIGHT`) instead of `AppThemeMode.SYSTEM`.

## 2. Azaan Tab Refinements & "Make a Donation" Card
- **Remove Test & Silence Controls from Azaan Tab**:
  - Remove the **Test Azaan**, **Test Tracker**, and **Silence** buttons from the Next Prayer hero card in `AzaanTimerScreen.kt`.
  - Keep the **Silence** action exclusively inside the active Azaan heads-up notification (and physical Volume Down button listener) in `AzaanPlaybackService.kt`.
- **Add "Make a Donation" Card Below Next Prayer Card**:
  - Directly below the Next Prayer hero card (and above the Daily Prayers list) on the Azaan tab, render a compact, distinct sage/emerald green banner card (`#1E6B52` / `#2A7B62` accent shade with soft cream/gold typography) containing:
    - **Heading (H3 style)**: `Make a Donation`
    - **Subheading (H4 style)**: `Read to know why I made this app and why I need your support?`
  - Tapping the card opens the external donation page directly in the user's browser.

## 3. Move "Test Azaan Notification" & "Test Salah Tracker" to Settings Tab
- Add a dedicated **Notification Diagnostics** card in `SettingsScreen.kt` with two buttons:
  - **Test Azaan Notification**: Checks/requests `POST_NOTIFICATIONS` permission on Android 13+ and triggers the full Azaan heads-up notification and foreground audio service (which includes the notification's **Silence** button).
  - **Test Salah Tracker**: Checks/requests `POST_NOTIFICATIONS` permission and triggers the vibration-only `'Offered {Prayer} prayers?' - [ On Time ] | [ Late/Qaza ]` notification.

## 4. Accurate Masjid Locator & GPS Turn-On Prompt
- **Why Distant Masjids Appeared Previously**:
  - Previously, when device GPS was turned off or had no cached fix, the app fell back to IP geolocation (which resolves to an ISP hub far away) and only queried strict `amenity=place_of_worship` + `religion=muslim` tags, missing local neighborhood masjids mapped as `building=mosque` or by name (`Masjid`, `Mosque`, `Jama Masjid`, `Musalla`).
- **Fixes to Implement**:
  1. **System GPS Turn-On Prompt**:
     - Check `LocationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)` and use Google Play Services `LocationServices.getSettingsClient(context).checkLocationSettings(...)` with a `LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000)`.
     - If device Location/GPS is turned off, immediately launch the native Android resolution dialog (`IntentSenderRequest` via `ActivityResultContracts.StartIntentSenderForResult`, with fallback to `Settings.ACTION_LOCATION_SOURCE_SETTINGS`) asking the user to turn on Location.
  2. **High-Accuracy GPS Coordinate Lock**:
     - Request a fresh `Priority.PRIORITY_HIGH_ACCURACY` GPS fix via `FusedLocationProviderClient.getCurrentLocation(...)` and remove the inaccurate IP-geolocation fallback when searching nearby masjids.
  3. **Deep Multi-Tag Masjid Discovery**:
     - Expand the Overpass & Photon/Nominatim spatial query within the 1 km radius (and 2.5 km fallback if needed) to match all ways, nodes, and relations tagged with:
       - `["amenity"="place_of_worship"]["religion"="muslim"]`
       - `["building"="mosque"]`
       - `["name"~"Masjid|Mosque|Musalla|Jama|Jame|Dargah|مسجد|جامع",i]`
     - Deduplicate nearby entries within 25 meters and sort strictly by exact Haversine distance from the user's live GPS coordinates.
     - Include a **"View All Nearby Masjids on Google Maps"** button at the top of the results so the user can also view unmapped small neighborhood musallas directly in Google Maps (`geo:lat,lng?q=masjid`).
