package com.seatrush.auth;

import com.seatrush.common.ApiException;
import com.seatrush.common.Hmac;
import com.seatrush.common.RateLimiter;
import com.seatrush.common.SeatRushProperties;
import com.seatrush.common.TxRunner;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AuthService {
    /** Hash of a random value: unknown emails cost the same time as wrong passwords. */
    private static final String DUMMY_HASH = "$2a$12$C6UzMDM.H6dfI/f/IKcEeO7ZlVxqkjvXJ3v5LQ4u1bAAfoKYKDlXy";
    private static final SecureRandom RANDOM = new SecureRandom();

    /** {@code gate} only decides whether the app shows the door scanner. Every scan checks the assignment again. */
    public record Profile(UUID id, String email, String fullName, String role, boolean gate) {}

    public record Session(String accessToken, long expiresInSeconds, Profile user, String refreshToken) {}

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder passwords;
    private final JwtEncoder jwt;
    private final SeatRushProperties props;
    private final RateLimiter limiter;
    private final JdbcClient jdbc;
    private final TxRunner tx;

    public Session register(String email, String password, String fullName, String ip) {
        if (limiter.increment("register:" + ip, Duration.ofHours(1)) > props.auth().registrationsPerHour()) {
            throw tooMany("Too many registrations from this network. Try again later.");
        }
        String normalized = normalize(email);
        String hash = passwords.encode(password); // slow on purpose, so kept outside the transaction
        try {
            return tx.call(() -> {
                if (users.existsByEmail(normalized)) {
                    throw emailTaken();
                }
                User user = users.saveAndFlush(new User(UUID.randomUUID(), normalized, hash, fullName.strip(),
                        User.Role.CUSTOMER, Instant.now()));
                return issue(user, UUID.randomUUID());
            });
        } catch (DataIntegrityViolationException e) {
            throw emailTaken();
        }
    }

    public Session login(String email, String password, String ip) {
        String normalized = normalize(email);
        SeatRushProperties.Auth cfg = props.auth();
        String accountKey = "login:" + normalized + ":" + ip;
        String ipKey = "login-ip:" + ip;
        if (limiter.current(accountKey) >= cfg.maxLoginFailures()
                || limiter.current(ipKey) >= cfg.maxLoginFailures() * 10L) {
            throw tooMany("Too many failed attempts. Try again in " + cfg.lockout().toMinutes() + " minutes.");
        }
        User user = users.findByEmail(normalized).orElse(null);
        boolean ok = passwords.matches(password, user == null ? DUMMY_HASH : user.getPasswordHash());
        if (user == null || !ok) {
            limiter.increment(accountKey, cfg.lockout());
            limiter.increment(ipKey, cfg.lockout());
            throw new ApiException(HttpStatus.UNAUTHORIZED, "BAD_CREDENTIALS", "Email or password is incorrect");
        }
        limiter.reset(accountKey);
        return tx.call(() -> issue(user, UUID.randomUUID()));
    }

    /**
     * Rotates the token. Presenting an already rotated token means it leaked, so the whole family is revoked.
     * The exception is the first few seconds after a rotation: a reload can lose the response that carried the new
     * cookie, and that must not sign an honest customer out. After a logout the family has no live token, so the
     * exception never applies.
     */
    public Session refresh(String token) {
        Session session = tx.call(() -> {
            RefreshToken current = refreshTokens.lockByHash(hash(token)).orElse(null);
            if (current == null || current.getExpiresAt().isBefore(Instant.now())) {
                return null;
            }
            if (current.getRevokedAt() != null) {
                boolean justRotated = current.getRevokedAt().isAfter(Instant.now().minus(props.auth().refreshReuseLeeway()));
                if (justRotated && refreshTokens.existsByFamilyIdAndRevokedAtIsNull(current.getFamilyId())) {
                    return issue(users.findById(current.getUserId()).orElseThrow(), current.getFamilyId());
                }
                refreshTokens.revokeFamily(current.getFamilyId(), Instant.now());
                return null; // commit the revocation, then reject
            }
            current.setRevokedAt(Instant.now());
            return issue(users.findById(current.getUserId()).orElseThrow(), current.getFamilyId());
        });
        if (session == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "SESSION_EXPIRED", "Your session has ended. Sign in again.");
        }
        return session;
    }

    public void logout(String token) {
        tx.run(() -> refreshTokens.lockByHash(hash(token))
                .ifPresent(t -> refreshTokens.revokeFamily(t.getFamilyId(), Instant.now())));
    }

    public Profile profile(UUID userId) {
        return users.findById(userId).map(this::describe).orElseThrow(() -> ApiException.notFound("Account"));
    }

    private Profile describe(User u) {
        boolean gate = u.getRole() == User.Role.ADMIN
                || jdbc.sql("SELECT EXISTS (SELECT 1 FROM venue_staff WHERE user_id = ?)").param(u.getId()).query(Boolean.class).single();
        return new Profile(u.getId(), u.getEmail(), u.getFullName(), u.getRole().name(), gate);
    }

    public Profile rename(UUID userId, String fullName) {
        return tx.call(() -> {
            User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("Account"));
            user.setFullName(fullName.strip());
            return describe(user);
        });
    }

    @Scheduled(cron = "0 17 3 * * *")
    void purgeExpiredTokens() {
        tx.run(() -> refreshTokens.deleteExpired(Instant.now()));
    }

    private Session issue(User user, UUID family) {
        Instant now = Instant.now();
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String refresh = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        refreshTokens.save(new RefreshToken(UUID.randomUUID(), user.getId(), family, hash(refresh),
                now.plus(props.auth().refreshTtl()), null, now));
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject(user.getId().toString()).issuedAt(now).expiresAt(now.plus(props.auth().accessTtl()))
                .claim("role", user.getRole().name()).claim("typ", "access").build();
        String access = jwt.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        return new Session(access, props.auth().accessTtl().toSeconds(), describe(user), refresh);
    }

    private String hash(String token) {
        return Hmac.sha256Hex(props.auth().jwtSecret(), "refresh:" + token);
    }

    private static String normalize(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    private static ApiException emailTaken() {
        return ApiException.conflict("EMAIL_TAKEN", "An account with this email already exists");
    }

    private static ApiException tooMany(String message) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", message);
    }
}
