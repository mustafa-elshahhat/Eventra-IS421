package com.eventra.model;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.Id;
import javax.persistence.OneToMany;

@Entity
public class Attendee {
    @Id
    @GeneratedValue
    private Long id;

    private String fullName;
    private String email;
    private String phone;
    private LocalDateTime createdAt;

    @OneToMany(mappedBy = "attendee")
    private List<Registration> registrations = new ArrayList<>();

    protected Attendee() {
    }

    public Attendee(String fullName, String email, String phone) {
        this(fullName, email, phone, ModelValues.nowInCairo());
    }

    public Attendee(String fullName, String email, String phone, LocalDateTime createdAt) {
        setFullName(fullName);
        setEmail(email);
        setPhone(phone);
        this.createdAt = Objects.requireNonNull(createdAt);
    }

    public Long getId() {
        return id;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = normalizeFullName(fullName);
    }

    public static String normalizeFullName(String fullName) {
        String name = ModelValues.text(fullName, "Full name", 2, 100);
        if (name.codePoints().noneMatch(Character::isLetter) || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Enter a valid name containing letters.");
        }
        return name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = normalizeEmail(email);
    }

    public static String normalizeEmail(String email) {
        String normalized = ModelValues.text(email, "Email", 1, 254).toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-z0-9_+%.'!#$&*/=?^~{|}`-]+@[a-z0-9.-]+\\.[a-z]{2,}")
                || normalized.contains("..") || normalized.startsWith(".") || normalized.contains(".@")
                || normalized.indexOf('@') > 64) {
            throw new IllegalArgumentException("Invalid email address.");
        }
        for (String label : normalized.substring(normalized.indexOf('@') + 1).split("\\.")) {
            if (label.isEmpty() || label.length() > 63 || label.startsWith("-") || label.endsWith("-")) {
                throw new IllegalArgumentException("Invalid email domain.");
            }
        }
        return normalized;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = normalizePhone(phone);
    }

    public static String normalizePhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return null;
        }
        String normalized = phone.replaceAll("[ ()-]", "");
        if (!normalized.matches("\\+?[0-9]{7,15}")) {
            throw new IllegalArgumentException("Phone must contain 7 to 15 digits.");
        }
        return normalized;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public List<Registration> getRegistrations() {
        return Collections.unmodifiableList(registrations);
    }

    void addRegistration(Registration registration) {
        if (!registrations.contains(registration)) {
            registrations.add(registration);
        }
    }

    void removeRegistration(Registration registration) {
        registrations.remove(registration);
    }
}
