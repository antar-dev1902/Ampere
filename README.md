# Ampere

Ampere is a console-based EV Charging Station Management and Billing System written in Java 17. Completed sessions, backups and exported receipts are stored in MySQL using JDBC.

## Prerequisites
- JDK 17 or newer on `PATH` (`javac` and `java`).
- A running MySQL server. Ampere defaults to localhost on port 3306 and uses the ampere database.
- MySQL Connector/J is included in `lib/mysql-connector-j-26.10.0.jar`.
- Always compile the full `src/` tree from the project root; compiling `AmpereApp.java` alone inside `src/ampere/app/` will fail because cross-package dependencies will not be on the source/class path.

## Running in VS Code on Windows

Open the project folder in VS Code and run `AmpereApp.java` in the integrated terminal. When prompted, enter your MySQL password. The app also accepts `AMPERE_DB_PASSWORD` from the environment. The default connection creates the ampere database if it is missing and the user has permission.

To rebuild from the project root in a Command Prompt terminal, run these lines. The jar command includes the MySQL driver in `out` for the short launch command.

```bat
javac -encoding UTF-8 --release 17 -d out -sourcepath src src\ampere\app\AmpereApp.java
cd out
jar -xf ..\lib\mysql-connector-j-26.10.0.jar com/mysql META-INF/services/java.sql.Driver
cd ..
java -cp out ampere.app.AmpereApp
```

The default MySQL account is `root`. Set `AMPERE_DB_USER` for a different account or `AMPERE_DB_URL` for a different JDBC URL. Give the account access to the database. Ampere creates its tables on startup.

## Package Layout
- `ampere.app` — entry point, console input helper, and menu (`AmpereApp`, `ConsoleMenu`, `ConsoleInput`)
- `ampere.vehicle` — vehicle model, validator, registry, and checked vehicle exceptions (`Vehicle`, `VehicleRegistry`, `VehicleRegistrationValidator`, `InvalidVehicleException`, `DuplicateVehicleException`)
- `ampere.request` — validated charging requests (`ChargingRequest`, `DuplicateChargingRequestException`)
- `ampere.charger` — charger hierarchy (`Charger`, `ACCharger`, `DCFastCharger`)
- `ampere.station` — bay grid, station coordination, and waiting queue (`ChargingBay`, `ChargingStation`, `StationLayout`, `WaitingQueue`)
- `ampere.thread` — charging worker and station monitor (`ChargingTask`, `StationMonitor`)
- `ampere.session` — live session state, immutable snapshots, and receipts (`ChargingSession`, `StationSnapshot`, `Receipt`)
- `ampere.billing` — peak-aware billing, energy meter, and reports (`BillingService`, `SimulatedEnergyMeter`, `SessionReportService`, `SessionCostComparator`)
- `ampere.storage` — JDBC database helper, session store, and background receipt export queue (`Database`, `SessionStore`, `ReceiptExporter`)

## Final Menu (`0`–`17`)
```text
1  Register
2  Bays
3  Request
4  Active and waiting
5  History
6  Wait until idle
7  Cancel session
8  Sort by cost
9  Totals and daily summary
10 Export receipt (queue)
11 Save history to database
12 Write database backup
14 Filter history by registration
15 Monitor sample
16 Expanded reports (1 Paged search, 2 Unique registrations, 3 Top 5 by cost)
17 Export results
0  Exit
```

Type `back` at any form prompt to cancel. Option 6 returns to the menu after at most 40 seconds if more vehicles are waiting. On exit, the station skips any remaining simulated delays after 35 seconds and completes accepted requests.

## Reports & Background Export
- **Option 10 (Export receipt):** Queues a completed receipt into `ReceiptExporter.ExportQueue` and prints `Export queued` immediately. The background worker saves the receipt text into the `receipt_exports` table independently while you continue using the menu.
- **Option 17 (Export results):** Calls `drainResults()` to display completed exports or export errors. Remaining export results are also drained and printed during normal shutdown before the history is saved to the `sessions` table.
- **Option 16 (Expanded reports):** Uses `SessionReportService` on a fresh `station.getHistory()` copy for paged search (optional registration, `yyyy-MM-dd` finish date, `AC`/`DC` type, page number with fixed size `10`), sorted unique registrations, and top-5 bills.

## Registration, Rates & Storage Paths
- **Registration Normalization:** Whitespace and ASCII hyphens (`-`) are removed and letters are uppercased with `Locale.ROOT`. The normalized registration must be 4–12 ASCII letters/digits (e.g. `PB01AB1234`).
- **Per-Run Registrations:** Vehicle details are in memory per run and must be registered again after restarting. Completed receipts persist in the database.
- **Charging Ticks & Rates:** Large requests use 100 ticks (about 35 seconds per session) and keep the full energy and cost. Normal ticks take `350 ms`. `AC` delivers up to `1 kWh/tick` (`12 Rs/kWh` off-peak), `DC` delivers up to `3 kWh/tick` (`18 Rs/kWh` off-peak), with `+3 Rs/kWh` peak surcharge for sessions starting `18:00`–`21:59` station-local time.
- **MySQL database:**
  - `sessions` table — primary completed history (loaded at start, saved by option 11 and on exit)
  - `sessions_backup` table — optional backup (option 12)
  - `session_ids` table — MySQL assigns unique IDs across open terminals
  - `receipt_exports` table — exported receipt text (option 10)

## End-to-End Sample Input
Start `java -cp out ampere.app.AmpereApp` with a fresh database and enter one line per prompt:

```text
1
Antarjot Singh
PB10AB4321
AC
40
3
PB10AB4321
AC
10
5
6
5
10
1
17
16
2
3
0
0
```

Expected outcome: registers `PB10AB4321`, charges `5 kWh` AC (`60 Rs` off-peak, `75 Rs` peak), queues receipt `#1` for background export, displays the export location (`receipt_exports` table, session_id=1), shows `PB10AB4321` in unique registrations and top-5 bills, saves the history to the `sessions` table, and exits cleanly.
