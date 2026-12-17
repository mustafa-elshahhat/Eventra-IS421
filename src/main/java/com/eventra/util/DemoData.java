package com.eventra.util;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

import com.eventra.service.AttendeeService;
import com.eventra.service.CategoryService;
import com.eventra.service.EventService;
import com.eventra.service.RegistrationService;
import com.eventra.service.VenueService;

/** Only AppSession's temporary demo database uses these fixtures. */
final class DemoData {
    private DemoData() {
    }

    private record Session(String title, int day, int hour, int minute, long venue, long category,
            int capacity, int reservations) {
    }

    static void create(Clock clock, BooleanSupplier closing) {
        ZoneId cairo = ZoneId.of("Africa/Cairo");
        LocalDate today = LocalDate.now(clock.withZone(cairo));
        Clock earlier = Clock.fixed(today.minusDays(40).atStartOfDay(cairo).toInstant(), cairo);
        var categories = new CategoryService();
        long technology = categories.create("Technology", "Software, engineering and emerging technologies.").id();
        long education = categories.create("Education", "Workshops, learning and teaching practice.").id();
        long business = categories.create("Business", "Entrepreneurship, careers and industry connections.").id();
        long other = categories.create("Other", null).id();
        categories.create("Arts & Culture", "Exhibitions, live performances and creative workshops.");
        categories.create("Community", "Volunteering and campus outreach.");
        categories.create("Science", "Research seminars and laboratory demonstrations.");
        categories.create("Sports", "Team activities, tournaments and fitness sessions.");
        var venues = new VenueService(earlier);
        long hall = venues.create("Main Auditorium", "Central Campus", "Cairo", 150).id();
        long studio = venues.create("Studio B", "Design Building", "Cairo", 40).id();
        long forum = venues.create("Conference Hall", "Business School", "Cairo", 80).id();
        long lab = venues.create("Computer Lab", "Computing Building", "Cairo", 50).id();
        long center = venues.create("Innovation and Entrepreneurship Center, West Wing",
                "Research Park", "Giza", 100).id();
        venues.create("Atrium Hall", "Student Center, North Campus", "Cairo", 120);
        venues.create("Library Seminar Room", "Central Library, Level 2", "Giza", 28);
        venues.create("Media Studio", "Arts Building, Garden Avenue", "Cairo", 45);
        venues.create("Nile Lecture Theatre", "12 University Road, East Campus", "Giza", 180);
        venues.create("Research Lab 3", "Science Center, Building C", "Alexandria", 36);
        venues.create("Workshop Hall", "Faculty of Engineering, Block 4", "Alexandria", 75);
        var schedule = new Session[] {
            new Session("AI & Data Summit", 1, 10, 0, hall, technology, 100, 85),
            new Session("Product Design Lab", 3, 14, 30, studio, education, 40, 37),
            new Session("Career Development Forum", 6, 9, 0, forum, business, 80, 65),
            new Session("Java Workshop", 8, 11, 0, lab, technology, 50, 24),
            new Session("Cloud Computing Day", 10, 13, 0, lab, technology, 50, 50),
            new Session("Teaching with Media", 12, 9, 0, studio, education, 40, 24),
            new Session("Student Founders and Entrepreneurship Conference", 15, 10, 0, center, business, 30, 17),
            new Session("Campus Book Club", 17, 14, 0, hall, other, 30, 0)
        };

        var events = new EventService(earlier);
        var attendees = new AttendeeService(earlier);
        var registrations = new RegistrationService(clock);
        var people = new ArrayList<Long>();
        String[] first = ("Amina Adham Aisha Amr Aya Basel Bassem Basma Bilal Dalia Dana Dina Eman Farah Farida Fady "
                + "Ghada Habiba Hala Hana Hassan Hazem Heba Ibrahim Jana Karim Khaled Laila Lara Layla Lina Malak "
                + "Mariam Marwan Mazen Mina Mona Nada Nader Nadine Naila Omar Rami Rana Reem Samir Salma Sara "
                + "Selim Shady Tarek Yasmin Youssef Ziad").split(" ");
        String[] last = "Adel Nabil Amin Said Fathy Zaki Mostafa Younis Samir Farid Khalil Hany Saad Osman Rashid".split(" ");
        for (int i = 0; i < 183; i++) {
            checkOpen(closing);
            String name = first[i % first.length] + " " + last[(i * 7 + i / first.length) % last.length];
            String email = name.replace(' ', '.') + "@example.org";
            String phone = i % 4 == 0 ? null : "+2010" + (10000000 + (i * 582749) % 89999999);
            people.add(attendees.create(name, email, phone).id());
        }

        var ids = new ArrayList<Long>();
        int person = 0;
        for (Session item : schedule) {
            var start = today.plusDays(item.day()).atTime(item.hour(), item.minute());
            long id = events.create(new EventService.Input(item.title(), null, start, start.plusHours(2),
                    item.capacity(), item.venue(), item.category())).id();
            ids.add(id);
            for (int i = 0; i < item.reservations(); i++) {
                checkOpen(closing);
                var booked = today.minusDays(1 + person * 7 % 13).atTime(8 + person * 13 % 11, person * 23 % 60);
                var atBooking = Clock.fixed(booked.atZone(cairo).toInstant(), cairo);
                new RegistrationService(atBooking).register(id, people.get(person++ % people.size()));
            }
            for (int week : new int[] { 3, 4 }) {
                checkOpen(closing);
                if (item.venue() == center && week == 3) {
                    var ongoing = today.minusDays(1).atTime(18, 0);
                    events.create(new EventService.Input("Campus Innovation Week", null, ongoing,
                            today.plusDays(1).atTime(19, 0), 80, center, education));
                    continue;
                }
                var past = start.minusWeeks(week);
                events.create(new EventService.Input(item.title(), null, past, past.plusHours(2),
                        item.capacity(), item.venue(), item.category()));
            }
        }

        var cancelled = today.plusDays(5).atTime(15, 30);
        long meetup = events.create(new EventService.Input("Alumni Networking Night", null,
                cancelled, cancelled.plusHours(2), 50, forum, business)).id();
        new EventService(clock).cancel(meetup);

        long nour = attendees.create("Nour Ali", "nour@example.org", null).id();
        long sara = attendees.create("Sara Ahmed", "sara@example.org", null).id();
        long omar = attendees.create("Omar Hassan", "omar@example.org", null).id();
        registrations.cancel(registrations.register(ids.get(3), nour).id());
        registrations.register(ids.get(1), sara);
        registrations.register(ids.get(0), omar);
    }

    private static void checkOpen(BooleanSupplier closing) {
        if (closing.getAsBoolean()) {
            throw new CancellationException("Preview closed");
        }
    }
}
