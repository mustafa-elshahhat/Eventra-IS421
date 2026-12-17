package com.eventra.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.Id;
import javax.persistence.OneToMany;

@Entity
public class Category {
    @Id
    @GeneratedValue
    private Long id;

    private String name;
    private String description;

    @OneToMany(mappedBy = "category")
    private List<Event> events = new ArrayList<>();

    protected Category() {
    }

    public Category(String name, String description) {
        setName(name);
        setDescription(description);
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = ModelValues.text(name, "Category name", 2, 50);
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = ModelValues.description(description, 250);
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
