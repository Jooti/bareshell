# Testing and validation

[Documentation index](README.md) | [BareShell introduction](../README.md)

## Validation

Use the existing JVM tests, debug assembly, and Android lint from the project
root (JDK/SDK environment setup is in [Development](development.md)):

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

For a focused task-model iteration:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests net.jooti.bareshell.LauncherTaskTest
```

First-use configuration checks:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests net.jooti.bareshell.LauncherConfigurationTest --tests net.jooti.bareshell.WelcomeStepTest
```

Focused font-size checks:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests net.jooti.bareshell.LauncherSettingsTest --tests net.jooti.bareshell.AppearanceTest
.\gradlew.bat :app:assembleDebug :app:lintDebug :app:assembleDebugAndroidTest
```

After installing both APKs on a disposable isolated emulator, run the font-size
mode of the native runner:

```powershell
& $adb -s <isolated-device> shell am instrument -w -e font_size true net.jooti.bareshell.test/net.jooti.bareshell.FirstUseInstrumentation
```

Require `Font-size persistence and appearance checks passed` and instrumentation
result code -1. This mode deliberately changes launcher settings/configuration:
never run it on a personal/shared installation. It checks all five presets with
both font families, Settings recreation/scroll retention, unchanged system
resources, native dialog scaling, Search input/results/query restoration after
a personalization broadcast, fresh-store persistence, and failed-save rollback
with explicit error status. System-font-change checks temporarily change the
isolated emulator's font scale and restore it afterward; System Sans Settings
checks also exercise RTL layout. Expected text sizes use Android SP conversion rather
than linear pixel multiplication; inflated theme dimensions allow pixel rounding.

Repeat on API 26 and 36 with default and large Android font settings, portrait
and landscape, and RTL. Newer isolated emulators are additional coverage only.
Recheck reboot/process-death persistence, favorite-page lower viewport, long
app/contact labels, the capped alphabet rail, welcome map/Start, wizard progress,
task/calendar drafts and pickers, and system font/locale/night-mode changes.
Ordinary labels must grow/wrap/scroll rather than shrink to hide clipping; touch
targets must remain at least 48dp even with Extra Small.

Focused calendar/compatibility checks:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests net.jooti.bareshell.CalendarModelTest --tests net.jooti.bareshell.LauncherConfigurationTest --tests net.jooti.bareshell.LauncherSettingsTest
```

The native runner also checks ICU calendar coverage, Persian new year, Chinese
leap months, continuous day choices, calendar month navigation, and saved-layout
welcome maps. Optional provider/editor checks create a uniquely named local
calendar fixture and delete only that fixture afterward. These checks require
calendar grants and must run only on a disposable isolated emulator:

```powershell
& $adb -s <isolated-device> shell pm grant net.jooti.bareshell android.permission.READ_CALENDAR
& $adb -s <isolated-device> shell pm grant net.jooti.bareshell android.permission.WRITE_CALENDAR
& $adb -s <isolated-device> shell am instrument -w -e calendar true net.jooti.bareshell.test/net.jooti.bareshell.FirstUseInstrumentation
```

Require instrumentation result code -1, not merely a zero ADB exit code.
Provider checks include ordinary create/edit, stale-edit rejection, read-only
calendars, all-day and recurring occurrences, actual internal-editor saving,
retained draft state, multi-calendar merging, and saving to the chosen write
default. Format checks verify exact abbreviated/full weekday output, year-free
MM/dd and dd/MM, regular date orders, and Persian calendar conversion.
Recheck permission denial/permanent denial/revocation,
provider errors, removed/duplicate-named calendars, recurrence edit handoff,
uncertain saves, large fonts/RTL/themes, day boundaries, and changing the
date system/locale while editing. API 26 and 36 validation remain required;
a newer isolated emulator is additional coverage only.

The dependency-free native instrumentation runner tests real preferences,
first-use eligibility, durable completion/default-Home handoff, explicit reset,
existing configuration preservation, invalid layouts, and failed-commit memory
rollback. It also checks that the welcome overlay hides live content and restores
it after Start, checks the guided swipes, four-box map geometry, and short Settings
copy. It deliberately changes launcher preferences: run only against a
disposable installation on an isolated emulator, never a personal/shared device.

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
& $adb -s <isolated-device> install -r app\build\outputs\apk\debug\app-debug.apk
& $adb -s <isolated-device> install -r app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
& $adb -s <isolated-device> shell am instrument -w net.jooti.bareshell.test/net.jooti.bareshell.FirstUseInstrumentation
```

Expect `First-use persistence and overlay checks passed` and instrumentation result code -1.

### Search app icons

Build debug and Android-test APKs, install both on a disposable isolated emulator
with at least two apps with distinct icons, and run:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests net.jooti.bareshell.NameSearchTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug
& $adb -s <isolated-device> shell am instrument -w -e search_icons true net.jooti.bareshell.test/net.jooti.bareshell.FirstUseInstrumentation
```

Require `Search icon identity and recycling checks passed` and instrumentation
code -1. The runner gives two installed apps identical display names and checks
that each Search row receives its own grayscale icon, with black/white contrast,
logical-start placement, package-aware accessibility descriptions, and unchanged
tap/hold callbacks. It checks icon replacement and clearing when recycling into
another app, heading, contact, and no-match row; All Apps/Top Apps stay text-only.
A removed component logs its icon failure and uses Android's default app icon.
Recheck long names, RTL, large fonts, dark/light/colored themes, scrolling, rapid
query replacement, returning from launched apps, and leaving Search while icons
load on API 26 and API 36. Icon loading must not block filtering or steal gestures.

### Release automation

Run publication/versioning tests without credentials or GitHub writes:

```powershell
node --test .github\scripts\release.test.cjs
```

These tests cover run-based versions and Android limits, checksum validation,
exact-commit tags, draft retries, upload failures, published-release reruns,
conflicting tags, and API failures. They use temporary fixtures, not real APKs.
The main-branch workflow runs them alongside the existing Android checks.

For Gradle version overrides, pass both properties, for example:

```powershell
.\gradlew.bat :app:assembleDebug -PciVersionName=0.1.123 -PciVersionCode=124
```

Also check that malformed versions, out-of-range codes, and supplying only one
property fail. Test signed release builds only with a disposable test keystore,
not the production key. Set the four signing environment variables described in
[Development](development.md), run `:app:assembleRelease`, and use SDK
`apksigner verify --verbose` and `aapt dump badging` to check the resulting APK's
signature, application ID, versionName, and versionCode. Check that partial
signing inputs fail and that debug assembly still works with those variables
unset. Remove the temporary key and clear the test environment afterward.

Workflow syntax can be checked with `actionlint` when available. Local checks
cannot verify repository permissions, tag rulesets, or Actions secrets: after
setup, confirm a real `main` run publishes both assets, verifies their checksum,
and leaves an already-published release unchanged on rerun.

On an isolated target emulator/phone:

1. Confirm BareShell appears in default Home app settings.
2. On a fresh install without grants, verify Top Apps defaults and the welcome
   overlay, not the wizard. Verify mock app rows match Top Apps, swipe left to
   people, swipe right back to apps and the four-box map, and ignored gestures.
   Verify accessible instruction taps and Start, Back, rotation/background/restart, large fonts,
   landscape, and no real app/contact/task actions or sample-data writes.
   Start must save completion before the default-Home offer, with failure/retry.
   From Settings, reset and complete the optional wizard using real swipes/shake.
   Check prompt order, refusal to reuse gestures, Back, and setup progress through
   a theme change or rotation; confirmed reset survives process death without
   initializing defaults or repeating the tour.
3. Relaunch and confirm layout and completed introduction persist. Existing
   configured/legacy installations must not receive new defaults or the tour.
   Test each forward/reverse pair, ignored
   destination-to-destination gestures, normal list scrolling, and Android Home.
4. Check Top Apps usage access/fallback, frequent short visits versus screen time,
   all six independent list-count options, and uncapped All Apps/Search.
   Tap an app to launch it and return Home.
5. Test contacts grant, denial, permanent denial, and revocation on both contact
   pages. Star/unstar system contacts and confirm Close Contacts refreshes and
   All Contacts orders stars first. Confirm inline contact actions and app search
   remains usable without contacts access.
6. Scroll All Contacts and All Apps to reveal the end-side alphabet rail. Test letter taps,
   dragging from B to X, the Fav shortcut, and auto-hide after releasing. Verify
   rail interaction does not trigger launcher gestures. Expand a contact and
   confirm the rail remains hidden, surrounding names dim but remain tappable,
   and nested numbers, default dialer/SMS handoffs, switching, and Back work.
7. Test combined search, empty queries, automatic input focus/keyboard on entry
   (including Search as Home), Back hiding the keyboard without reopening it,
   keyboard dismissal when leaving Search, query preservation on recreation,
   and selection/replacement of the previous query on re-entry.
   Search for X with substring matches such as Box and Firefox installed: X must
   appear first, also for `x` and `  x  `. Check longer exact names and shared
   exact names across packages; retain order within exact and partial groups,
   leave contacts in their previous order, and keep blank queries empty.
   With a test app whose application and launcher activity labels differ, verify
   Top Apps (when included), All Apps, and Search use the launcher label, search
   finds that name, and tapping still opens the correct activity. Check an
   installed WebAPK separately from a website shortcut pinned in another
   launcher: the latter is not imported. Recheck after returning Home.
8. Check light/dark, large fonts, landscape, repeated Home, and restart/unlock.
9. Verify recovery through system Home settings. After authorized testing on a
   borrowed device, restore its original launcher selection and permissions.
10. Long-press blank Home space for Settings; verify moving/paused swipes and
    text/control interactions do not open it. Test confirmed/canceled reset and
    history clearing, persistence failures, and retention of unrelated settings.
11. Open contacts and use View contact from each contact surface, including
    no-phone contacts. Verify exact point increments, no points for closing,
    submenus, typing, refresh, return, or recreation; check missed-day decay,
    score-zero expiry, identity changes/deletion, and permission revocation.
12. In setup, select Tasks as Home and as a destination. Test Home-only setup,
    four-swipe capacity on single-touch/no-shake hardware, five destinations
    with multitouch or shake, Back through selection and assignment, and
    recreation during setup. Confirm All Apps/All Contacts default to Not
    included, the other non-Home pages default to Included, and Add/Remove
    choices survive Back. Upgrade a legacy setup without changing its
    Home/shortcuts; rerun setup to enable Tasks.
13. Add today, past, and future tasks, including RTL/LTR titles and multiline
    notes. Verify section ordering/counts, overdue carryover, automatic due-date
    grouping, date-picker cancellation, immutable original dates after repeated
    postponement, note-only saving, finish/cancel/reopen, and restart persistence.
14. Check single-task expansion, muted surrounding titles, keyboard/Back,
    rotation during editing and saving, draft protection on task switches,
    navigation and Android Home, explicit failure/retry feedback, dark/light
    themes, large fonts, and RTL layouts. Confirm wizard reset and clearing
    contact history preserve tasks.
    Quick actions must precede note/date details and work without opening an
    editor. Edit/Save/Discard are separate; Save returns to details. Check
    transitions while a write is pending and recreation without duplicate saves.
15. Check all five theme previews and both font samples, actual launcher/input/
    dialog colors, System night-mode changes versus forced themes, restart
    persistence, scroll position after selection, and explicit save failure/retry.
16. Assign each two-finger direction using real multitouch input; check forward
    and same-finger-count reverse navigation, staggered lifts, starts over text/
    inputs, pinches, opposing directions, a late second finger, and a third
    finger. Verify ordinary scrolling and one-finger shortcuts are unchanged.
17. Compare Top Apps and Close Contacts at short/long counts, including 20.
    The first item should remain near the one-third boundary, with the top
    area fixed during scrolling and contact expansion. Check reduced spacing
    and a usable lower viewport in landscape with large text.
18. Verify Set as default/Not now only after successful introduction completion
    or a successful optional wizard save, no repeat
    after declining or chooser cancellation, already-default suppression, Home
    launch behavior, Settings status/retry, and recreation without duplicate
    prompts. Keep the original launcher installed and untouched on shared devices.
19. Confirm short, separate Theme/Font headings, explanations, and independent selection.
    Inspect the logo in launcher masks and themed-icon light/dark modes; verify
    packaged identity `net.jooti.bareshell`, label BareShell, and private Settings.
20. Hold names on Top Apps, All Apps, Close Contacts, All Contacts, and both Search
    result types. Verify inline App Info/Up/Down and View/Edit/Up/Down order,
    ordinary tap behavior, one active expansion, consumed holds with no tap
    point, Back/query/page dismissal, restored selection, dimming/anchor behavior,
    hidden alphabet rails, and blank-space Settings holds.
21. Check app numeric points at 599,999/600,000/1,200,000 accumulated milliseconds,
    foreground-entry deduplication, manual ranking without usage access, and
    unchanged alphabetical/Search order. Check +50 stars, non-stars outranking
    stars, and zero/negative starred exclusion. Successful View/Edit earns one
    tap point; Up/Down applies only +/-10 and leaves interaction recency alone.
22. Verify repeated adjustments, cancellation, positive/negative daily decay,
    missed days, backward clocks, restart, rotation during a pending write,
    explicit save failure, and no stale cached ranking after a successful write.
    Upgrade a version-1 contact database without losing tap points, reconcile
    changed/deleted identities and negative-only rows, and confirm contact-history
    clearing removes both contact balances but preserves app adjustments/stars/tasks.
    Exercise queued writes racing a clear, permission revocation, removed apps,
    and unavailable App Info/View/Edit handlers on an isolated device.
23. Verify every hold-menu action closes options, including failed handoffs and
    Up/Down writes. Tap a lower-ranked contact enough to overtake another: the
    points must persist without moving rows while details/options remain open.
    Switch contacts, refresh, and rotate without reordering; close the expansion
    or leave/return to apply the latest ranking. Confirm Settings displays the
    installed version name and build number, including CI version overrides.

Run these checks on Android 16/API 36 and Android 8.0/API 26 for the target and
minimum supported versions. Newer emulators provide additional compatibility
coverage, not proof of API 26 compatibility.
