package com.eventra.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.Id;
import javax.persistence.OneToMany;

@Entity
public class Venue {
    @Id
    @GeneratedValue
    private Long id;

    private String name;
    private String address;
    private String city;
    private int capacity;

    @OneToMany(mappedBy = "venue")
    private List<Event> events = new ArrayList<>();

    protected Venue() {
    }

    public Venue(String name, String address, String city, int capacity) {
        setName(name);
        setAddress(address);
        setCity(city);
        setCapacity(capacity);
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = ModelValues.text(name, "Venue name", 2, 100);
    }

    public String getAddress() {
        return address;
    }

    public void setAddress(String address) {
        this.address = ModelValues.text(address, "Address", 3, 200);
    }

    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = ModelValues.text(city, "City", 2, 60);
    }

    public int getCapacity() {
        return capacity;
    }

    public void setCapacity(int capacity) {
        this.capacity = ModelValues.capacity(capacity);
    }

    public List<Event> getEvents() {
        return Collections.unmodifiableList(events);
    }

    void addEvent(Event event) {
        if (!events.contains(event)) {
            events.add(event);
        }
    }

    void removeEvent(Event event) {
        events.remove(event);
    }
}
