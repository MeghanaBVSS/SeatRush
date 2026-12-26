package com.seatrush.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "users")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class User {
    public enum Role { CUSTOMER, ADMIN }

    @Id
    private UUID id;
    private String email;
    private String passwordHash;
    @Setter
    private String fullName;
    @Enumerated(EnumType.STRING)
    private Role role;
    @Column(updatable = false)
    private Instant createdAt;
}
