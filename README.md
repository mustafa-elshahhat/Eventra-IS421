# Eventra

**Event Management System · IS421 — Object Oriented Database**

Eventra 1.0.0 is a JavaFX desktop application for scheduling events, managing attendees and registrations, and tracking venue use and seat capacity. ObjectDB stores the application's Java entities in a bundled persistent database.

![Eventra Dashboard showing upcoming events, capacity, recent registrations, and the category chart](docs/screenshots/01-dashboard.png)

## Features

- Schedule events by venue and category, with venue conflict and seating-capacity checks.
- Maintain attendee profiles and manage bookings, cancellations, and reactivations.
- Browse the Dashboard and four reports covering occupancy, registrations, venues, and categories.

## Technology

Java 21, JavaFX 21 with FXML, ObjectDB 2.9.6, `javax.persistence` and JPQL, Maven Wrapper, and JUnit 5. Dependency versions are in the [Maven project file](pom.xml).

## Quick start on Windows

Install a JDK 21 distribution, set `JAVA_HOME` to the JDK, and open PowerShell in the project root. The first run requires internet access to download Maven and project dependencies.

```powershell
.\mvnw.cmd javafx:run
```

Normal mode opens the populated [`data/eventra.odb`](data/eventra.odb) relative to the working directory. Committed edits are visible after restart when you launch from the same project root. The bundled baseline contains **25 events, 180 attendees, 312 registrations, 11 venues, and 8 categories**.

For a temporary dataset seeded relative to today, run the isolated demo mode. The app removes the temporary database on normal shutdown.

```powershell
.\mvnw.cmd "-Deventra.mode=demo" javafx:run
```

Run the full automated suite from the project root.

```powershell
.\mvnw.cmd clean verify
```

## Eclipse setup

1. Add JDK 21 under **Window → Preferences → Java → Installed JREs** and select it for Eventra.
2. Choose **File → Import → Maven → Existing Maven Projects** and select the folder containing `pom.xml`.
3. Open [`com.eventra.Main`](src/main/java/com/eventra/Main.java) and choose **Run As → Java Application**. In the run configuration, set the working directory to the Eventra project root so normal mode opens the bundled file.

## Database and JPQL

The persistent classes are Event, Attendee, Registration, Venue, and Category. Four bidirectional relationships connect them. Registration stores the association between an attendee and an event with a generated ID, status, and timestamps. [Database design and CRUD matrix](docs/database-design.md)

![Five persistent entities with their attributes and relationship multiplicities](docs/entity-relationships.svg)

The application defines **38 production JPQL statements** for lookup, validation, and reports. The query reference explains named and positional parameters, typed results, joins, grouping, and database-side aggregation. [JPQL examples and inventory](docs/queries.md)

## Screenshots

![Upcoming Events view in chronological order](docs/screenshots/02-events.png)

![Event Occupancy report with seat totals and occupancy by event](docs/screenshots/09-event-occupancy.png)

[Event details](docs/screenshots/03-event-details.png) · [Create event](docs/screenshots/04-create-event.png) · [Attendees](docs/screenshots/05-attendees.png) · [Registrations](docs/screenshots/06-registrations.png) · [Venues](docs/screenshots/07-venues.png) · [Categories](docs/screenshots/08-categories.png) · [Attendee Registrations](docs/screenshots/10-attendee-registrations.png) · [Venue Utilization](docs/screenshots/11-venue-utilization.png) · [Category Analysis](docs/screenshots/12-category-analysis.png) · [About Eventra](docs/screenshots/13-about.png)

## Project team

| Student Name | Student ID | Group |
| --- | --- | --- |
| Mostafa Elshahat Elsayed Abdelaziz | 105853 | Group 2 |
| Mohamed Abdelhalim Mahmoud Abdelhalim Emam | 105983 | Group 2 |
| Malak Elnabawy Ibrahim | 99354 | Group 2 |
| Mina Samuel Nasif Salib | 106311 | Group 2 |

## Academic supervision

**Course instructor** Dr. Ahmed Saeed

**Teaching assistants** Eman Rady and Shahd Mostafa

## Third-party notices

[Inter font license](src/main/resources/assets/fonts/OFL.txt) · [Lucide icon license](src/main/resources/assets/icons/LICENSE.txt)
