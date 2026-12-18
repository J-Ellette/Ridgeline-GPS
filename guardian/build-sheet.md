# Ridgeline GPS: Guardian · standalone Android build sheet

Proposed sessions for an independent app. See the [Guardian reference](guardian.md), [badge](Ridgeline%20Guardian%20Emergency%20Badge.png) and [shared architecture](../docs/app-family.md). Outdoors X8 remains the delivery and source roadmap.

### G01 · Free standalone host

- [ ] Choose the application ID and create an Android application in this folder. Configure Compose, Hilt, worker startup, notification navigation and app-specific resources.
- [ ] Host the shared Guardian page in a scrollable screen. Provide location and units without requiring a hiking profile. Decide which restriction context to include.
- [ ] Verify a quiet initial baseline, an in-area test warning, an unavailable source and a notification tap with no account or recorded hike.

### G02 · Handoff between installed apps

- [ ] Scope installed-app detection to embedded hosts. Decide how consent, denied permissions and uninstall restore local coverage before enabling the upgrade link.
- [ ] Test both installation orders with Outdoors and Guardian. Confirm one alert and no unintended deletion of history when switching hosts.

### G03 · Guardian Pro

- [ ] Define the independent purchase and restore flow and explicit saved-place consent. Preserve current-area warnings in Lite.
- [ ] Coordinate saved-place matching with X8D and X8G. Test expiry, revocation, overlapping areas and offline recovery before enabling delivery.
