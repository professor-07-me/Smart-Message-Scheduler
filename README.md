# Smart Message Scheduler 0.3
Manual (default), Schedule in WhatsApp, and experimental Automatic (off by default) modes.
**This corrective patch has not been built with Gradle or tested on a device.**

## Incomplete handoffs
The handoff is saved to disk before the app alarm is paused and WhatsApp opens. If the process is killed or the
phone restarts, opening the app (or booting) pauses the message, cancels its alarm and asks whether you scheduled it.
A late alarm for such a message only shows a reminder. "Not scheduled" returns it to Draft with no alarm.
Editing keeps the same ID; an unanswered handoff stays a Draft. Android cannot run any of this while the app is
force-stopped. Cancelling or stopping tracking here does NOT cancel anything in WhatsApp.
Eligibility limits in Settings only control what this app accepts; you choose and confirm the time in WhatsApp.

## Build
1. Extract, open the folder in a recent Android Studio, accept SDK 36, use JDK 17+, let Gradle sync (internet needed).
2. Tests: `./gradlew testDebugUnitTest` (Windows: `gradlew.bat`)
3. Debug APK: `./gradlew assembleDebug` -> app/build/outputs/apk/debug/
4. Install: `adb install app/build/outputs/apk/debug/app-debug.apk`
5. Signed APK/AAB: Build > Generate Signed App Bundle or APK.

Versions are pinned and may not be the newest.

## Features (Android build unverified)
One-time, daily, weekly, monthly schedules; drafts; edit; duplicate; pause/resume; cancel; contact picker;
multiple attachments with cleanup; search and status filter; recent activity; FAILED on missing file; DB migration 1 to 2;
alarm recovery; manual WhatsApp send.

## Missing
Custom recurrence, sorting options, separate screens and Navigation, onboarding, splash, settings, privacy policy,
thumbnails and file sizes, Hilt, WorkManager, DataStore, database/instrumented tests, extra docs, APK/AAB.

## Limits
You press Send in WhatsApp; with files you also pick the recipient. Drafts have no alarm.
A repeating series is stopped by cancelling its upcoming entry. Force-stop blocks alarms until the app is opened.

## UI
Light teal theme based on the reference PDF; Home, Messages, Activity, Settings and a compose screen.

## Sending modes
Manual (default): notification, then you press Send. Automatic: text only, phone unlocked, needs the accessibility service.
The chat title must match the number, or (with Contacts allowed) the unique saved name.
A tap on Send is recorded as Unverified, never Sent. If nothing was tapped, the message stays Ready to send.
A failed check is logged in Activity with counts such as `[box=0 title=1 send=0 editable=1 nodes=120]` (no message text).
The 0.2 verification changes have not been tested on a device. Turn the accessibility service off and on after updating.

## Vivo T4x / OriginOS 6 (menu names may differ)
Allow notifications and exact alarms. For a sideloaded APK: App info > menu > Allow restricted settings, then
Accessibility > Downloaded apps > Scheduler auto send. Enable Autostart, allow background pop-ups and
high background power use for the app, and lock it in Recents.

## Schedule in WhatsApp (0.3)
Text, one-time messages. The app opens the chat in regular WhatsApp; you long-press Send and set the time there.
Your answer is stored as `SCHEDULED_IN_WHATSAPP_UNVERIFIED`, never `SENT`. The app cannot verify, edit or cancel
the WhatsApp schedule: "Stop tracking" only changes the record here. An app alarm is paused before WhatsApp opens.
The 10 minute / 14 day limits are app-side checks, editable in Settings.

Automatic mode is experimental and off after updating, until you turn it on again.
Update by installing over the old app; uninstalling deletes your data. Do not install an older version afterwards:
it cannot read the new status. Not tested on a device.
