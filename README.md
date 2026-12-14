# Ampere

Ampere is a console-based EV Charging Station Management and Billing System written in Java 17. Completed sessions, backups and exported receipts are stored in a database using plain JDBC.

## Prerequisites
- JDK 17 or newer on `PATH` (`javac` and `java`).
- A JDBC driver jar. The SQLite driver is included in `lib/sqlite-jdbc-3.36.0.3.jar`, so no database server needs to be installed.
- To use MySQL (or another database) instead, change `URL`, `USER` and `PASSWORD` in `src/ampere/storage/Database.java` and add that database's driver jar to the classpath.
- Always compile the full `src/` tree from the project root; compiling `AmpereApp.java` alone inside `src/ampere/app/` will fail because cross-package dependencies will not be on the source/class path.

## Compiling and Running (Windows PowerShell)

Run from the project root (`Ampere/`):

```powershell
New-Item -ItemType Directory -Path out -Force | Out-Null
$javaFiles = @(Get-ChildItem -LiteralPath src -Recurse -Filter '*.java' -File | ForEach-Object FullName)
javac -encoding UTF-8 --release 17 -Xlint:all -d out $javaFiles
java -cp "out;lib/sqlite-jdbc-3.36.0.3.jar" ampere.app.AmpereApp
```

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
13 Restore database backup
14 Filter history by registration
15 Monitor sample
16 Expanded reports (1 Paged search, 2 Unique registrations, 3 Top 5 by cost)
17 Export results
0  Exit
```

## Reports & Background Export
- **Option 10 (Export receipt):** Queues a completed receipt into `ReceiptExporter.ExportQueue` and prints `Export queued` immediately. The background worker saves the receipt text into the `receipt_exports` table independently while you continue using the menu.
- **Option 17 (Export results):** Calls `drainResults()` to display completed exports or export errors. Remaining export results are also drained and printed during normal shutdown before the history is saved to the `sessions` table.
- **Option 16 (Expanded reports):** Uses `SessionReportService` on a fresh `station.getHistory()` copy for paged search (optional registration, `yyyy-MM-dd` finish date, `AC`/`DC` type, page number with fixed size `10`), sorted unique registrations, and top-5 bills.

## Registration, Rates & Storage Paths
- **Registration Normalization:** Whitespace and ASCII hyphens (`-`) are removed and letters are uppercased with `Locale.ROOT`. The normalized registration must be 4–12 ASCII letters/digits (e.g. `PB01AB1234`).
- **Per-Run Registrations:** Vehicle details are in memory per run and must be registered again after restarting. Completed receipts persist in the database.
- **Charging Ticks & Rates:** Normal ticks take `350 ms`. `AC` delivers up to `1 kWh/tick` (`12 Rs/kWh` off-peak), `DC` delivers up to `3 kWh/tick` (`18 Rs/kWh` off-peak), with `+3 Rs/kWh` peak surcharge for sessions starting `18:00`–`21:59` station-local time.
- **Database (SQLite file `data/ampere.db`, created automatically):**
  - `sessions` table — primary completed history (loaded at start, saved by option 11 and on exit)
  - `sessions_backup` table — optional backup (options 12 and 13)
  - `receipt_exports` table — exported receipt text (option 10)

## End-to-End Sample Input
Start `java -cp "out;lib/sqlite-jdbc-3.36.0.3.jar" ampere.app.AmpereApp` and enter one line per prompt:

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
