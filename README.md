# LibreTale

[Русский](README.ru.md)

LibreTale is an open-source Android audiobook player for readers who have an account with a **DAISY Online Delivery library**, such as Logos. Sign in with your library account to browse its collection, listen online or download books for later. LibreTale is designed for blind and low-vision readers and requires **Android 12 or later**.

## Highlights

- **Listening statistics.** Compare audiobook and radio time today, over 7 or 30 days or across all recorded history. See daily activity, rankings and incoming data. Book data counts library responses and audio. Radio data is estimated from app traffic during playback, station checks and directory requests after deducting book data. Tracking starts with version 0.15.0.
- **Internet radio.** Search the built-in [Radio Browser](https://www.radio-browser.info/) directory by name or filter by country, genre, language and tag. Search within the country, language and tag lists to see matching options and station counts. Select a station to listen in the background. The history button next to Favorites opens your last 30 stations. Long-press a station in history or the directory and choose About station. LibreTale selects a Radio Browser mirror and requests public details by station ID or, for older entries, by name. Details are cached in memory for ten minutes. Full updates are available ten minutes after success or one minute after failure. Optional ranking contributions are off by default. If enabled in radio settings, Radio Browser receives the public station ID when playback starts and can see the IP address. Local stations and availability checks are excluded. If the city is missing, Android may look up an approximate locality using the station coordinates. Directory updates show a summary of changes. Search by tag offline, or prefix a word with # to search tags only. Copy the website and stream URLs from About station. Tap a tag in About station to clear other filters and browse that tag. Checks adapt to network, memory and thermal conditions. With Android HttpEngine (Android 14 or S Extensions 7 and later), checks start at the current limit, up to 500 on unmetered Wi-Fi or Ethernet. Longer host queues get priority. The check screen explains reduced limits. The fallback limit is 100, with at most three checks per host during a scan. Station check shows progress, estimated time remaining and results, and lets you pause and resume. Open Settings → Internet radio to update the directory, check streams, hide unavailable stations, add HTTPS streams or export the entire directory. Under Manage stations, select a station to edit, delete or export it. Import accepts a LibreTale JSON file with one or more stations and updates matching stream URLs.

- **Your library’s catalog.** Browse the sections supplied by the server, search by title or author using text or voice, and return to the same position in a list after opening a book.
- **Online and offline listening.** The player supports LKF audiobooks as well as standard Android audio. Download books for offline playback and resume from your saved position.
- **Resumable downloads.** Pause a download or reopen the app to continue from the first unfinished track. Playback caches recent tracks and preloads the next one on unmetered connections.
- **Audiobook playback controls.** Adjust speed from 0.5× to 4×, jump between tracks, enable smart rewind after a long pause, set a sleep timer and control background playback from the notification.
- **Accessible, adjustable interface.** Buttons have text labels for TalkBack and Jieshuo. Choose from 40 themes, including 30 dark themes, and adjust text size, interface scale and contrast. The interface is available in English and Russian.

## Install

Download the signed `LibreTale-<version>.apk` from the [latest stable release](https://github.com/AkhmetshinRustem/LibreTale/releases/latest) or the [apk folder](apk/) and open it on Android. The public APK has debugging disabled and is signed with the existing LibreTale certificate for in-place updates. The stable release includes `SHA256SUMS.txt` for checking the download.

## Build from source

Install JDK 17 or later, Android SDK Platform 35 and Build Tools 35.0.0. Open the project in Android Studio or set `ANDROID_HOME` to the SDK path. Run `.\gradlew.bat :app:assembleDebug :app:lintDebug` on Windows or `sh ./gradlew :app:assembleDebug :app:lintDebug` on Linux and macOS. The test APK is written to `app/build/outputs/apk/debug/`. Gradle may download dependencies on the first build.

The version in `app/build.gradle` uses `X.Y.Z` for major, medium and small changes. Advancing a component resets the components to its right. Each release increments Android's `versionCode`.

## Use

- Sign in with a compatible library address and your credentials. Add and switch accounts in Settings → Accounts. The password is visible while editing the active account and is stored encrypted with Android Keystore.
- Search by text or voice, browse the menu supplied by your library, and return to the previous catalog list at its saved position. My Books contains added and downloaded titles. Downloaded books are available offline.
- Play from the saved position, adjust speed, and manage background playback from the notification. Play and pause are available in the collapsed notification. Skip and hide are available in the expanded notification.
- The player shows elapsed and remaining time for the book and track. Approximate durations are marked `≈`. Ratings and reviews appear when the library provides them. Descriptions use available results from the library, FantLab, Wikipedia and Open Library, with sources shown separately.
- The interface supports Russian and English. By default it uses the system language where supported and English otherwise. Settings include 30 dark and 10 light themes, Dark Olive by default, high contrast, and adjustable text size and weight.

## Compatibility and accessibility

The network client uses the [DAISY Online Delivery specification](https://daisy.org/activities/standards/dodp/specification-for-the-daisy-online-delivery-protocol-v1/). LibreTale supports standard Android audio and LKF tracks up to 128 MB. LKF tracks are prepared in the private cache, and downloaded books are stored in private app files.

The interface uses native Android controls, labeled actions and headings for screen readers. When testing on a device, check sign-in, catalog navigation, search, book opening, seeking and pause with TalkBack and Jieshuo, including at the largest text size.

## License

LibreTale uses the GNU General Public License version 3 only ([GPL-3.0-only](LICENSE)). The [Java adaptation of the LKF decoder](app/src/main/java/org/libretale/reader/LkfDecoder.java) includes the [MIT notice](app/src/main/assets/LKF-LICENSE.txt). The original [LKF module](https://pkg.go.dev/github.com/kvark128/lkf) sources for v0.1.0 are included with the LibreTale release as `lkf-v0.1.0-source.zip`.
