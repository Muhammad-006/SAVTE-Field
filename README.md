# SAVTE Field

A field officer's companion to SAVTE, for CSC303 Mobile Application Development.
Muhammad Bilal (FA23-BCE-062), Muhammad Haroon Yousaf (FA23-BCE-122), Muhammad Athar Khatak (FA23-BCE-059)

The phone receives sightings from a gateway on a private network, shows the evidence and where the vehicle is expected next, and records an officer's decision. It keeps working without a signal. No cloud service is involved, and all data is synthetic.

## Run it

**App:** open this folder in Android Studio, let Gradle sync, and press Run. The first sync downloads libraries, so it needs internet once. On the sign-in screen, choose **Demo as officer** or **As operator** to try everything with no gateway.

Use a JDK between 17 and 21 for Gradle (Settings, Build Tools, Gradle, Gradle JDK). Newer ones do not work with this Gradle version.

**Real streets:** the app first shows an invented district. To use the real area around COMSATS Islamabad, run this once with internet, then build again and restart the gateway:

    python tools/make_osm_map.py

**Gateway:** needs Python 3.11 or newer.

    gateway\run.bat          (Windows)
    ./gateway/run.sh         (Linux, macOS)

It prints the address to type on the phone. The emulator always uses `10.0.2.2:8000`. A real phone must be on the same Wi-Fi, and Windows may ask to allow Python through the firewall.

| Account | Password | Role |
| --- | --- | --- |
| `officer` | `officer123` | Officer |
| `ayesha` | `officer123` | Officer, useful for showing a conflict |
| `operator` | `operator123` | Operator: can overrule decisions, pause and close targets |

Options: `--speed 4` for faster traffic, `--reset` to start with an empty database, `--no-simulator` for no traffic, `--auto-approve 0.85` or `--auto-approve off` to change automatic approval.

## How it is built

    :app     Compose screens, view models, notifications, camera, background work
      |
    :data    Room database, network client, sync engine, sessions, PIN
      |
    :domain  Pure Kotlin: models, rules and repository interfaces. No Android at all.

Dependencies point one way, and Gradle enforces it. `AppContainer` builds the object graph with plain constructors.

**One source of truth.** Screens only read the Room database. The network writes to the database, never to the screen, so online and offline are the same code path.

**Reading.** A WebSocket carries numbered events. Each event and the new position are saved in one transaction. After a drop the phone reconnects with its last position and receives only what it missed. If the gateway's database was replaced, the phone fetches a fresh snapshot.

**Writing.** A decision is applied locally and put in the `outbox` table in one transaction. It waits six seconds, which is what makes Undo honest, and is then sent in order. Each decision carries an id made on the phone, so a retry cannot count twice. If someone else decided first, the gateway answers with a conflict and the officer is told.

**Automatic approval.** A sighting confirms itself when the appearance is 0.80 or more **and** the plate matches exactly **and** the target's plate is trusted. Everything else waits for a person. The approval is logged under the name SAVTE. An officer can flag it and an operator can overrule it. Both the gateway and the demo use this rule (`logic.approves_itself`, `AutoApproval`).

**Where the data comes from.** The gateway tells the phone whether sightings are simulated or from cameras, and the Alerts screen always says so.

**Swappable gateway.** `Gateway` is an interface with two implementations: `RemoteGateway`, and `DemoGateway`, which runs the simulator on the phone. The SAVTE command node can become a third without touching anything above it.

**Arrival windows** use the SAVTE formula: distance over 1.25 times the speed minus 3 s, to distance over 0.75 times the speed plus 3 s. Without a speed, 30 to 75 km/h is assumed. The amber stretch on the map is where the car can be between those two limits.

**Database.** The app has six tables with indices, exported schemas, migrations, and no destructive fallback. The gateway uses strict SQLite tables with foreign keys and checks. Triggers make decisions and the audit log append-only, and each log entry carries a hash of the one before, so tampering shows.

**Security.** Tokens are encrypted with a key held in the Android keystore. Refresh tokens work once, and reusing one ends the session. The PIN is stored as a salted PBKDF2 hash, with a growing lockout that survives restarts. Backups are off, and photos lose their location data. The gateway uses plain HTTP, so put it behind TLS on any network you do not control.

## Proposal, feature by feature

| | Feature | Where |
| --- | --- | --- |
| F1 | Login with roles, PIN lock | `ui/auth`, `SessionManager`, `PinManager` |
| F2 | Live alert feed | `ui/feed`, `SyncEngine` |
| F3 | Evidence and a bar per signal | `ui/sighting` |
| F4 | One-tap decision with a note | `ui/sighting`, `RoomSyncStore.enqueue` |
| F5 | Map with arrival windows | `ui/map`, MapLibre |
| F6 | Target profile with photo | `ui/targets`, CameraX |
| F7 | Offline mode | `RoomSyncStore`, `SyncEngine`, `OutboxWorker` |
| F8 | Notifications and audit log | `Notifier`, `LiveFeedService`, `ui/activity` |

**The map** is drawn by MapLibre, as the proposal planned, but with no tile server. The streets travel inside the app and the gateway, so the map works with no internet. `tools/make_osm_map.py` makes that file from OpenStreetMap: it puts cameras on real junctions and measures the real road between them. Street names are pictures drawn by the app, because MapLibre would otherwise download fonts.

## Tests

    gradlew test                      rules, sync engine, demo gateway, PIN (30 tests, no phone needed)
    gradlew connectedAndroidTest      Room merge rules and Compose components (needs a phone or emulator)
    cd gateway && python -m pytest    gateway and map maker (32 tests)

## Adding things

- **A new signal:** add it to `Signals`, give it a weight in `Confidence`, and add one `SignalBar` in `SightingScreen`.
- **A new queued change:** add a `Kind`, a payload class, and one line each in `SyncEngine.send` and `RoomSyncStore.overlay`.
- **A database change:** raise the version in `SavteDatabase`, write a `Migration`, and commit the exported schema.
- **A new map:** run `tools/make_osm_map.py --centre latitude,longitude --name "Place"`. `tools/make_map_pack.py` makes the invented district again. The gateway starts a new database for a new map and keeps the old one beside it.

Fonts are Barlow (SIL OFL) and icons are Lucide (ISC). Both licences are in `licenses/`. MapLibre is BSD-2-Clause. Street data is © OpenStreetMap contributors (ODbL), and the map shows that credit.
