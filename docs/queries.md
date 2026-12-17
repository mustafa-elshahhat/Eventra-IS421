# JPQL in Eventra

The production source defines 38 distinct JPQL statements, including two named queries. JPQL selects Java entities and navigates their fields and relationships. DAO methods bind values separately from query text. Named parameters use `:name` and positional parameters use `?1` with `setParameter(1, value)`.

A `TypedQuery<T>` declares the expected Java result type. For example, `TypedQuery<Long>` returns a count and `TypedQuery<Object[]>` returns rows with several projected values. `getResultList()` returns zero or more rows. `getSingleResult()` reads a single result, such as the row from an ungrouped aggregate. `@NamedQuery` stores a reusable definition on an entity. The DAO looks it up with `createNamedQuery`.

## Representative production queries

### Event schedule in start order

[EventDAO.findAll](../src/main/java/com/eventra/dao/EventDAO.java) lists the schedule. `SELECT e` returns Event entities, and `ORDER BY` uses the start date followed by the ID for ties. It takes no parameters and returns `List<Event>` through `getResultList()`.

```sql
SELECT e FROM Event e ORDER BY e.startDateTime, e.id
```

### Count active events

The named definition [Event.countActive](../src/main/java/com/eventra/model/Event.java) runs in [ReportDAO.countActiveEvents](../src/main/java/com/eventra/dao/ReportDAO.java). The positional parameter `?1` binds `EventStatus.CANCELLED`. `WHERE` excludes cancelled events. `COUNT` produces one `Long` via `getSingleResult()`.

```sql
SELECT COUNT(e)
FROM com.eventra.model.Event e
WHERE e.status <> ?1
```

### Upcoming capacity and date range

The named definition [Event.upcomingOverview](../src/main/java/com/eventra/model/Event.java) runs in [ReportDAO.upcomingOverview](../src/main/java/com/eventra/dao/ReportDAO.java). It binds `:scheduled` to the scheduled state and `:now` to the current Cairo local timestamp. `COUNT`, `SUM`, `MIN`, and `MAX` return one row containing the number of events, total seats, earliest start, and latest start. The DAO maps the row to an `Overview`, with zero capacity and null endpoints for an empty schedule.

```sql
SELECT COUNT(e), SUM(e.capacity), MIN(e.startDateTime), MAX(e.startDateTime)
FROM com.eventra.model.Event e
WHERE e.status = :scheduled
  AND e.startDateTime > :now
```

### Confirmed registrations by category

[ReportDAO.confirmedByCategory](../src/main/java/com/eventra/dao/ReportDAO.java) joins each registration to its event using `JOIN r.event`. `GROUP BY` returns one row per matching category ID with its confirmed count. The named parameters bind scheduled and confirmed enum states, a lowercased category search term, and optional event-start bounds.

```sql
SELECT e.category.id, COUNT(r)
FROM com.eventra.model.Registration r JOIN r.event e
WHERE e.status = :scheduled
  AND LOCATE(LOWER(e.category.name), :term) > 0
  AND (:since IS NULL OR e.startDateTime >= :since)
  AND (:until IS NULL OR e.startDateTime < :until)
  AND r.status = :confirmed
GROUP BY e.category.id
```

### Average allocated capacity by category

[ReportDAO.categoryTotals](../src/main/java/com/eventra/dao/ReportDAO.java) groups events by category. The returned rows contain a category ID, active event count, and `AVG` of event capacity. The parameters bind the scheduled enum, a lowercased category term, and optional start bounds. Each event contributes once to the average.

```sql
SELECT e.category.id, COUNT(e), AVG(e.capacity)
FROM com.eventra.model.Event e
WHERE e.status = :scheduled
  AND LOCATE(LOWER(e.category.name), :term) > 0
  AND (:since IS NULL OR e.startDateTime >= :since)
  AND (:until IS NULL OR e.startDateTime < :until)
GROUP BY e.category.id
```

The report queries interpret an inclusive date selection as a start-inclusive, end-exclusive timestamp range in Cairo local time. Null bounds leave that end of the range open. An empty search term matches all. The search expressions above use the `LOCATE(LOWER(field), :term)` argument order exercised with ObjectDB 2.9.6.

## Dashboard and reports

| View | JPQL work in ObjectDB | Calculation and presentation in Java |
| --- | --- | --- |
| Dashboard | Count active events and attendees, aggregate upcoming capacity and date range, count registrations by event and status, group upcoming events by category, and fetch bounded previews | Sum confirmed groups, subtract booked seats from capacity, compute weighted occupancy, and count full and nearly full events. The previews show up to four events and three recent registrations. |
| Event Occupancy | Select filtered event rows and group registration counts by event and status | Merge the rows by event ID, preserve events with zero registrations, and calculate seat balances and weighted occupancy. Cancelled events appear as closed and are excluded from seat totals. |
| Attendee Registrations | Select registration projections with optional event, state, and registration-time filters | Apply attendee name or email search and count current confirmed and cancelled records and distinct attendees. |
| Venue Utilization | Select venues and event intervals within the event date range | Classify each interval by its Cairo display state and count it against its venue. A venue is unused when it has no non-cancelled events in scope. |
| Category Analysis | Aggregate active event counts, average capacities, upcoming counts, and confirmed registrations | Merge query results onto the category list by ID, retaining empty categories. A category without active events has no average capacity to display. |

Weighted occupancy is `100 × total confirmed seats ÷ total allocated seats`, with zero for an empty denominator. The Dashboard uses upcoming events. The Event Occupancy report uses the non-cancelled events in its filtered result. The captured Dashboard shows 212 confirmed seats out of 580 allocated seats, displayed as 36.6%. The queries aggregate capacity from Event records so multiple registrations for the same event never multiply its seat allocation. [ReportService](../src/main/java/com/eventra/service/ReportService.java) · [ReportTotals](../src/main/java/com/eventra/service/ReportTotals.java)

## Inventory of 38 definitions

Each method below identifies one distinct production query. The two named definitions are counted once through their DAO callers. Changing filter values or result limits reuses the same definition.

| Source | Definitions | Methods |
| --- | ---: | --- |
| [ReportDAO](../src/main/java/com/eventra/dao/ReportDAO.java) | 15 | `countActiveEvents` (Event.countActive), `upcomingOverview` (Event.upcomingOverview), `countAttendees`, `eventRows`, `bookingCounts`, `bookings`, `upcomingByCategory`, `categoryTotals`, `confirmedByCategory`, `venueSchedule`, `attendees`, `venues`, `categories`, `attendeeCounts`, `allCategoryCounts` |
| [EventDAO](../src/main/java/com/eventra/dao/EventDAO.java) | 6 | `findAll`, `findByVenue`, `findByCategory`, `hasVenueConflict`, `minimumVenueCapacity`, `hasRegistrations` |
| [AttendeeDAO](../src/main/java/com/eventra/dao/AttendeeDAO.java) | 4 | `findAll`, `findByEmail`, `emailExists`, `hasRegistrations` |
| [RegistrationDAO](../src/main/java/com/eventra/dao/RegistrationDAO.java) | 6 | `findAll`, `findByEvent`, `findByAttendee`, `findByEventAndAttendee`, `countConfirmedByEvent`, `findConfirmedByEvent` |
| [VenueDAO](../src/main/java/com/eventra/dao/VenueDAO.java) | 3 | `findAll`, `exists`, `hasEvents` |
| [CategoryDAO](../src/main/java/com/eventra/dao/CategoryDAO.java) | 4 | `findAll`, `findByName`, `nameExists`, `hasEvents` |

Entity lookups by ID, inserts, managed updates, and deletes use the entity manager lifecycle API. [Database design](database-design.md)
