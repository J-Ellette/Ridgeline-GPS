# Ridgeline GPS Android app family

The proposed family uses one Gradle build with independently installable phone apps. [Outdoors](../app/build.gradle.kts) is the existing phone target. [Wear OS](../wear/build.gradle.kts) has its own target. The other three product directories hold artwork and planning documents. They do not yet produce APKs.

| Product | Folder | Build plan | Membership |
| --- | --- | --- | --- |
| Outdoors | `app/` | [Android build sheet](../Ridgeline%20GPS%20%E2%80%94%20Android%20Build%20Sheet.md) | Ridgeline Pro |
| Guardian | `guardian/` | [Guardian](../guardian/build-sheet.md) | Free Lite and independent Guardian Pro |
| MTB | `mtb/` | [MTB](../mtb/build-sheet.md) | Ridgeline Pro |
| Offroad | `offroad/` | [Offroad](../offroad/build-sheet.md) | Ridgeline Pro |

Keep the Outdoors application ID, release signing, storage and `:app` task names stable. Each future application needs a distinct ID, launcher, permissions, version history, signing configuration and release pipeline. A shared account can grant the same entitlement across apps. It does not give one installed app automatic access to another’s database, offline maps, permissions or preferences. See [product decisions](pro-free-features.md).

## Dependency boundaries

Application targets own navigation, permission entry points, service startup and product branding. They consume library modules and never depend on a sibling application. Keep product-specific menus and navigation out of core data and model code.

- **Guardian.** `:core:guardian` handles checks and notifications. [`:feature:guardian`](../feature/guardian/build.gradle.kts) owns the Compose settings and inbox. Outdoors routes to it through Profile and provides the current-place fire restrictions component. Another host can provide its own context without depending on Profile or Map. Shared UI utilities provide the minute clock and accessible section headings.
- **Data.** `:core:guardian` currently exposes `:core:data`, which depends on the database, interop and BRouter. Extracting the UI alone does not remove routing code. Inspect the standalone runtime classpath and release artifact before deciding whether to split the data module.
- **Map and navigation.** Inventory the existing map renderer, offline archives, location services, routing and recording before reusing whole screens. Follow Session 28A’s activity profile direction. Put pace, access filters, routing costs and wording behind a product choice. Preserve hiking behavior as the regression baseline.
- **Services.** Share account and storage infrastructure where appropriate. Keep Guardian administration rights separate from Pro membership. No standalone app should require access to the staff archive.

## Shared work

### Family 01 · Share the Guardian screen

- [x] Move the watch page, report details and resources into a feature library.
- [x] Let the host supply fire restrictions at the watch position. Keep the clock and heading independent of the map and profile modules.
- [ ] Verify the Outdoors settings flow, permission refusal, fire restrictions and notification routing on a device.

### Family 02 · Prepare separate installations

- [ ] Decide package IDs, deep links and the plan for coexisting notifications before releasing the second phone app.
- [ ] Audit background jobs, content-provider authorities, app links, backup and database migrations for each package.
- [ ] Test co-installation, uninstall and reinstall, two accounts on one phone, and purchase restoration. Confirm no duplicate alerts and no silent transfer of location history.
- [ ] Build each affected host when a shared library changes. Publish each product on its own schedule.

### Family 03 · Separate activity rules

- [ ] Test one route with hiker, bike and vehicle access rules. Make forbidden and unknown access distinguishable.
- [ ] Verify time estimates, recording labels, exports and offline routing against each host’s selected activity.
- [ ] Confirm the existing Outdoors route, estimates and recordings still work with no profile migration.
