# Database design

Eventra stores Java entities in the embedded ObjectDB file [`data/eventra.odb`](../data/eventra.odb). The model uses field access through `javax.persistence` annotations and navigates persistent object references.

![Eventra persistent entities and relationship multiplicities](entity-relationships.svg)

## Persistent entities

Every entity declares `@Entity` and uses a generated `Long id` annotated with `@Id` and `@GeneratedValue`. Types below are the declared Java types.

| Entity | Purpose | Persistent scalar fields beyond `id` | Persistent relationships |
| --- | --- | --- | --- |
| [Event](../src/main/java/com/eventra/model/Event.java) | A scheduled activity and its seat allocation | `String title, description`; `LocalDateTime startDateTime, endDateTime, createdAt`; `int capacity`; `EventStatus status` | Required `Venue venue` and `Category category`; inverse `List<Registration> registrations` |
| [Attendee](../src/main/java/com/eventra/model/Attendee.java) | A participant profile | `String fullName, email, phone`; `LocalDateTime createdAt` | Inverse `List<Registration> registrations` |
| [Registration](../src/main/java/com/eventra/model/Registration.java) | The booking between an event and an attendee, with its own identity and lifecycle | `LocalDateTime registeredAt, cancelledAt`; `RegistrationStatus status` | Required `Event event` and `Attendee attendee` |
| [Venue](../src/main/java/com/eventra/model/Venue.java) | A location and its maximum seating capacity | `String name, address, city`; `int capacity` | Inverse `List<Event> events` |
| [Category](../src/main/java/com/eventra/model/Category.java) | A classification used for filtering and reporting | `String name, description` | Inverse `List<Event> events` |

`@Entity` marks a class for persistence and JPQL. `@Id` identifies the primary key, and `@GeneratedValue` delegates assignment to the provider. ObjectDB resolves persistent object identity by entity type and identifier across persistence contexts. `Event.status` and `Registration.status` use `@Enumerated(EnumType.STRING)`. Event also declares the two named queries used by the Dashboard. [Query reference](queries.md)

## Relationships and ownership

| Required owning reference with `@ManyToOne(optional = false)` | Inverse collection with `@OneToMany` | Multiplicity |
| --- | --- | --- |
| `Event.venue` | `Venue.events`, `mappedBy = "venue"` | One venue may have zero or more events |
| `Event.category` | `Category.events`, `mappedBy = "category"` | One category may have zero or more events |
| `Registration.event` | `Event.registrations`, `mappedBy = "event"` | One event may have zero or more registrations |
| `Registration.attendee` | `Attendee.registrations`, `mappedBy = "attendee"` | One attendee may have zero or more registrations |

The owning reference records the association. `mappedBy` gives the field name on the owning side so the provider can resolve the inverse collection. The association methods also keep both sides consistent in memory.

Events and attendees are conceptually many-to-many. The model implements this with two bidirectional one-to-many relationships through Registration. A registration has its own generated ID, status, registration timestamp, and nullable cancellation timestamp. The service looks up the attendee–event pair before creating a link. Reactivation updates the same registration and renews its registration timestamp.

## Persistence and transactions

[Database.java](../src/main/java/com/eventra/util/Database.java) creates an `EntityManagerFactory` for the file and opens an `EntityManager` for each unit of work. DAOs use `find` to retrieve by identity, `persist` to manage new objects, `remove` for deletion, and JPQL for selections and aggregates. Changes to managed entities are tracked during the transaction.

A service write begins one transaction and shares its manager across validation and mutation. A commit persists the changes together. On failure, the helper rolls back an active transaction, then closes the manager. Cancelling an event and its confirmed registrations is one transaction. Multi-query report reads share a manager and run under the application's synchronization for writes.

## Supported CRUD operations

| Entity | Create | Read | Update | Delete |
| --- | --- | --- | --- | --- |
| Event | Schedule with a venue and category | List, filter, and open details | Edit upcoming active events or cancel before start | Events without registrations before their start |
| Attendee | Add a profile | Search, list, and open details | Edit name, email, and phone | Profiles without registrations |
| Registration | Book an upcoming event with available capacity | List, filter, and open details | Cancel or reactivate subject to event state and capacity | Cancelled links for upcoming active events |
| Venue | Add a location | Search, list, and open details | Edit location and capacity within scheduling constraints | Venues without events |
| Category | Add a classification | Search, list, and open details | Edit name and description | Categories without events |

## Bundled database

The approved file contains 25 events, 180 attendees, 312 registrations, 11 venues, and 8 categories. Languages and Sports each have zero related events, including when cancelled events are counted. The remaining categories have at least one event. The attendee emails use example.org, and all attendee phone fields are empty. Normal mode retains committed changes after restart. Demo mode opens a separate temporary file.
