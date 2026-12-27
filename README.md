# Fast Files (`uk.co.dbak91.fastfiles`)

A **~350 KB**, pure native Kotlin Android file manager with **zero internet permission**, **zero ads**, **persistent default file sorting**, and **lag-free image thumbnails**.

## Why Fast Files?

### 1. Persistent Default File Sorting (Built Front-and-Center)
Tired of file managers resetting your sort order every time you open a folder?
* Choose your preferred **Default sort order** once in **Settings → Browsing & Default Sorting** — or promote any folder's sort order with **⋮ → Sort by → Set current as default**:
  * **Name (A–Z)** / **Name (Z–A)**
  * **Date (Newest first)** / **Date (Oldest first)**
  * **Size (Largest first)** / **Size (Smallest first)**
* Applies consistently across folder browsing and category views (`Downloads`, `Videos`, `Images`, `Audio`, `Documents`, `APKs`).
* Also includes a persistent **Show hidden files (`.dotfiles`) by default** toggle.

### 2. Zero Ads & Zero Internet Permission (100% Offline by Design)
* `android.permission.INTERNET` is **not even declared** in `AndroidManifest.xml`.
* Unlike popular Play Store file managers that still launch empty ad splash/interstitial screens on resume even behind a local firewall, Fast Files is physically incapable of fetching ads, phoning home, or interrupting you when switching back to your files.

### 3. Pure Native Kotlin — Ultra-Rapid (~350 KB APK)
* Written directly against the Android SDK + Kotlin stdlib with **zero AndroidX, Compose, or cross-platform runtime bloat**.
* Instant cold startup, clean Material layout, proper Android 16 predictive-back navigation stack, and full edge-to-edge system bar inset handling so bottom action bars are never hidden behind 3-button navigation.

### 4. Fast, Lag-Free Image Thumbnails
* Tiny rounded image previews (`96×96` downsampled via `BitmapFactory.Options.inSampleSize` + `RGB_565`) decoded asynchronously on a 3-thread pool with an **8 MB `LruCache`** and ViewHolder recycling guards — keeping large photo folders silky-smooth without memory spikes.

### 5. Complete Daily File Management
* **Clean Home Dashboard:** Internal storage usage card, 3×2 quick categories (`Downloads`, `Videos`, `Images`, `Audio`, `Documents`, `APKs`) with background-computed sizes, and `NEW FILES`.
* **Tap vs. Hold Flow:** Single tap opens files directly (including a fast built-in monospace viewer for `.txt`, `.log`, `.json`, `.xml`, `.md`, and source code). **Hold (long-press)** any file or folder for a centered dialog with **Open**, **Open with...**, **Open as...** (`Text`, `Image`, `Audio`, `Video`, `*/*`), **Extract ZIP**, **Copy**, **Move**, **Rename**, **Share**, **Details**, and **Delete**.
* **Multi-Select & ZIP:** Tap right-side selection circles for **Select All**, **Copy / Move → Paste here**, **Compress to ZIP**, **Extract ZIP**, **Share**, and **Delete**.
* **Theme Control:** Switch independently between **Light (Default)**, **Dark**, or **Match phone setting** in **Settings**.

## Download & Install

Download `FastFiles-Signed.apk` (and verify with `FastFiles-Signed.apk.sha256`) from [GitHub Releases](https://github.com/dbak91/FastFiles/releases). Supports Android 8.0+ (tested on Pixel 8a / Android 16).

## Build from Source

```powershell
# Initialize local DPAPI-protected release keystore (first time only)
.\scripts\Initialize-ReleaseSigning.ps1

# Build signed Release APK (~350 KB)
.\scripts\Publish-Sideload.ps1
```

## License

This project is licensed under the [MIT License](LICENSE) — free for anyone to use, modify, and distribute.
