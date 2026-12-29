# JobApplier (Standalone Android App)

Standalone Kotlin + Jetpack Compose companion app inspired by `job-applier` — runs 100% on-device with zero PC/Playwright dependency, zero bundled API keys, and zero personal data.

## Features
- **5 Pre-Wired Public ATS Career Boards (135 feeds bundled):** Greenhouse, Lever, Ashby, SmartRecruiters, and Workday across 4 balanced slots (`default_career_sites.json`).
- **Slot Filtering & Scan Visibility:** Filter the feed directly by **All Slots / Slot 1–4** with live per-slot counts and **`S1`–`S4`** badges, plus **Last scan** time/slot and **Next auto-sync** countdown/slot on the Jobs header.
- **Companies by Slot + AI Career-Site Discovery:** View, search, toggle, open, or remove companies per slot, and add new companies on demand — Gemini suggests candidate ATS boards, the app **live-verifies them over HTTPS**, load-balances into the least-filled slot, and shows an async floating progress toast (`SUCCESS` / `FAILURE` with reason).
- **Manual or Auto-Sync (WorkManager):** Run **Sync All / Sync Slot 1–4** anytime, or switch **Sync Mode → Auto** in Settings (`4h` / `6h` / `12h` / `24h` interval) to rotate slots in the background with match notifications.
- **Boundary-Safe Exclusion Filter + Gemini AI Scorer:** Filters out excluded tech stacks (`Node.js`, `JavaScript`, `TypeScript`, `React/Angular/Vue`, `Frontend`), blacklists, and stale postings (>7 days) before calling Gemini with structured JSON output, error-body parsing, `Retry-After` handling, smart daily-quota skip, and model fallback (`gemini-3.5-flash-lite` / `gemini-3.8-flash` / `gemini-3-flash`). Includes **Check Models** and **Reset Defaults** in Settings.
- **AI Screening Answer Helper:** Draft truthful answers from your profile/resume inside any job detail sheet with one-tap copy buttons.
- **External Apply + Floating Quick-Fill Ball:** Tapping **Apply Externally** opens the job in your default browser and launches a draggable clipboard helper ball (`SYSTEM_ALERT_WINDOW`) with 1-tap copy rows (Name, Email, Phone, Address, Experience, CTC, Notice Period, LinkedIn, GitHub, Portfolio, Skills, Suggested Pitch). Tap outside the panel to minimize, drag downward to the `×` zone to remove, and feel haptic feedback across interactions.
- **Dedicated Docs Tab (Cover Letters & Resume):**
  - Native A4 PDF **cover letter generator** saving to **`Documents/cover-letters/<Company>_Cover_Letter_<YYYY-MM-DD>.pdf`** with visible path, field inputs, optional `cover_letter_values.json` / `cover_letter_template.json` imports, and **From Profile** auto-fill.
  - Built-in **`PdfRenderer` viewer** showing inline page-1 previews for both cover letters and PDF resumes, automatic preview right after generation, full multi-page viewing, external open, share (`FileProvider`), copy path, and delete.
- **Persistent In-App Browser (LinkedIn / Naukri / ATS):** Keeps login cookies private on-device, preserves matching WebView UA/Client Hints, handles 2FA popup redirects, includes Desktop/Mobile toggle & recovery banner, blocks native app deep links, offers explicit 1-tap **`Score Page`** (zero background scraping), and renders one-tap profile copy chips.
- **Minimized Form-Based Settings:** All Settings sections start collapsed to prevent accidental edits, use structured form inputs instead of raw JSON text boxes, and seamlessly accept both **flat Android** and **nested Python `job-applier`** JSON imports (`profile.json`, `preferences.json`) with UTF-8 BOM tolerance.
- **Android Share Sheet, Light/Dark Theme & Custom Icons:** Share job URLs/JD text directly into JobApplier, full light + AMOLED dark contrast, custom adaptive/monochrome launcher icon, and hardware-backed **Android Keystore (AES-256-GCM)** encryption for `GEMINI_API_KEY`.
- **Home-Screen Widgets (Adaptive Light/Dark):** **Match Pulse & Sync** (counts, scan timing, 1-tap Sync, deep-linked tiles), **Top Ready Matches** (top 3 highest-scoring roles opening directly to their detail sheet), and **Quick Actions** (Sync, Score Link, Quick-Fill Ball, Docs/Cover Letter).

## Build & Test
```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug --no-daemon
```

## Signed Release Build
Create a gitignored `keystore.properties` in the project root (never commit it or your `.jks` file):
```properties
storeFile=path/to/jobapplier_release.jks
storePassword=YOUR_STORE_PASSWORD
keyAlias=jobapplier
keyPassword=YOUR_KEY_PASSWORD
```
Then run:
```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleRelease --no-daemon
```

## Privacy & Security
- Zero embedded API keys or personal resume/profile files.
- `GEMINI_API_KEY` is encrypted on-device with Android Keystore (`AES-256-GCM`) and excluded from cloud backups.
- Keystores, `keystore.properties`, `local.properties`, APKs, and personal JSON/PDF exports are excluded in `.gitignore`.
