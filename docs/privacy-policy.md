# Ridgeline GPS Privacy Policy

**Effective date:** _to be set before the first Play Store release_
**Contact:** _contact email to be added before the first Play Store release_

Ridgeline GPS is a hiking and navigation app. It is built to work offline, and your trail data stays on your device.

## What stays on your device

The following are stored only in the app's private storage on your phone:

- trails you save, routes you plan, and your waypoints
- hikes you record, including GPS track points, markers you drop, and any heart rate, steps and calories added to them
- your body weight and maximum heart rate, if you enter them for calorie estimates and heart-rate zones
- the Bluetooth heart-rate strap you pair (its name and Bluetooth address)
- offline map regions you download
- your settings, such as units, theme and high contrast

We do not upload this data to any server. The only exception is a service you connect yourself, such as Strava (see below), which gets your hikes because you asked for them to be sent there. If you uninstall the app, Android deletes it. The app turns off Android's cloud backup for its data, so it is not copied to Google Drive either.

## Crash and performance reports

To find and fix bugs, the app sends crash and performance reports to [Sentry](https://sentry.io), a service run by Functional Software, Inc. When the app crashes or reports an error, it sends:

- the error and the app code where it happened (the stack trace)
- the app version, and the device model, Android version, language, time zone, and available memory and storage
- the screens visited and actions taken just before the error (for example, "opened the Profile tab")
- a random installation ID, used to count how many devices are affected. It is not linked to your name, email address or account.
- for a small sample of sessions, timings of app start-up, screen loads and database queries

Reports **never** include:

- your location, GPS tracks, routes or saved trails
- any health or fitness data: heart rate, steps, calories, body weight or workouts
- screenshots or recordings of your screen
- your name, email address, contacts or other account information

Our Sentry project is set not to store IP addresses. Sentry deletes reports after a limited retention period set by our plan. You can read [Sentry's privacy policy](https://sentry.io/privacy/) for more detail.

## Location

The app uses your location only on your device: to show where you are on the map, to record hikes you choose to record, and to guide you along a route you choose to follow (including off-route alerts). Your location is not sent to us, to Sentry or to anyone else.

Two features hand your location or a place to another app, and only when you tap them:

- **Share my position** opens Android's share sheet with your current or last known coordinates, the time and a map link. You choose which app, and who, gets it.
- **Directions to the start** opens your maps app (such as Google Maps) with the trail or route's starting point, so it can give you directions there. That app's own privacy policy then applies.

## Health Connect

Health Connect is Android's on-device store for health and fitness data, which apps such as Samsung Health, Fitbit and Garmin Connect also use. Ridgeline GPS uses it only if you switch it on in **Profile → Connected apps**, and only for the kinds of data you allow when Android asks.

If you switch it on, Ridgeline GPS:

- **writes** each hike you record as a hiking workout: its start and end time, distance, height climbed and estimated calories. It writes the hike's GPS route only if you also switch on route sharing.
- **reads** the heart rate and steps other apps (such as your watch's) recorded during your hikes, to show them with the hike. It reads them only while you're using the app.
- **reads** walks, hikes and runs other apps saved, with their routes where you allow it, when you choose to bring them in as recordings.

This data stays on your phone. It is not sent to us, to Sentry or to anyone else, it is never used for advertising, and it is never sold or shared. Data written to Health Connect is kept there until you delete it; data brought into Ridgeline GPS is kept with your recordings until you delete the recording or uninstall the app.

You can see and change the permissions, and see or delete the stored data, in Health Connect at any time. Switching Health Connect off in Ridgeline GPS hands back every permission. Use of information received from Health Connect follows the Health Connect permissions policy, including its Limited Use requirements.

Ridgeline GPS is not a medical device. Heart rate, calories and other figures are estimates for your own interest and must not be used for medical purposes.

## Heart-rate straps and step counting

If you pair a Bluetooth heart-rate strap in **Profile → Connected apps**, Ridgeline GPS connects to it while you record (and while that screen is open) and saves its readings with your hike. Android asks you to allow "Nearby devices" first. Ridgeline GPS uses Bluetooth only to find and talk to heart-rate straps, never to work out where you are.

If you allow **Physical activity**, Ridgeline GPS counts steps with your phone's step counter while you record, and saves the total and your cadence with the hike.

These readings stay on your phone like the rest of your hikes, and are sent to a connected service only as part of a hike you send there.

## Strava

Ridgeline GPS can send your hikes to Strava if you switch Strava on in **Profile → Connected apps** and sign in to Strava. Then:

- **What is sent:** each hike you finish while Strava is connected, once, as an activity file with its name, GPS track, times, elevation, and heart rate and cadence if they were recorded. Older hikes are sent only if you send them from their page. They go directly from your phone to Strava.
- **What we get from Strava:** your Strava sign-in (tokens that let the app upload for you) and, for each hike sent, its activity number on Strava, to show a "View on Strava" link. Nothing else is read from your Strava account.
- **Where it is kept:** on your phone only. The sign-in is encrypted, and is not included in backups.
- **The sign-in service:** signing in to Strava needs a secret key that can't be kept safely inside an app, so one step goes through the Ridgeline GPS sign-in service (auth.ridgelinegps.com, run on Cloudflare). It passes your one-time sign-in code and tokens between your phone and Strava and stores nothing; it doesn't see your hikes.
- **Stopping:** switch Strava off at any time. Ridgeline GPS then asks Strava to revoke its access and deletes everything it holds from Strava: the sign-in and the activity numbers. Hikes already on Strava stay there; delete them on Strava if you want them gone. You can also remove Ridgeline GPS's access in Strava's settings (My Apps).

What Strava does with your hikes is covered by [Strava's privacy policy](https://www.strava.com/legal/privacy). Ridgeline GPS doesn't use anything from Strava for advertising, analytics or AI, and doesn't share it with anyone.

## Children

Ridgeline GPS is not directed at children under 13, and we do not knowingly collect personal information from them.

## Changes to this policy

If this policy changes, we will update it here and change the effective date. Significant changes will also be noted in the app's release notes.
