# Changelog: 0.3 corrective patch
- Edits update the row in place (was delete and insert), keeping ID, activity history and handoff marker. No schema change.
- An edit of an unanswered handoff is saved as Draft with no alarm.
- Handoff marker is committed to disk before pausing and opening WhatsApp.
- Recovery on app open, boot and alarm; prompt returns until answered.
- Alarms that arrive over a minute before the saved time are ignored (needed now that edits keep the ID).
- Stop tracking remembers the handoff so Duplicate still warns; Draft/Paused handoffs show the WhatsApp warning.
- New tests in RecoveryTest.kt; FakePort updated for the new interface.
- CI artifact renamed to v0.3; README updated.

Not recoverable: a marker already orphaned by an edit made before this patch. Check WhatsApp's scheduled messages.
