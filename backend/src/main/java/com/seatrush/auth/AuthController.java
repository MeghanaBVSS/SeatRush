package com.seatrush.auth;

import com.seatrush.common.ApiException;
import com.seatrush.common.CurrentUser;
import com.seatrush.common.SeatRushProperties;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
class AuthController {
    private static final String COOKIE = "sr_refresh";

    // BCrypt only reads 72 bytes, so longer passwords are rejected instead of silently truncated.
    record RegisterRequest(@NotBlank @Email @Size(max = 254) String email,
                           @NotBlank @Size(min = 10, max = 72) String password,
                           @NotBlank @Size(max = 80) String fullName) {}

    record LoginRequest(@NotBlank @Size(max = 254) String email, @NotBlank @Size(max = 72) String password) {}

    record ProfileRequest(@NotBlank @Size(max = 80) String fullName) {}

    record SessionResponse(String accessToken, long expiresInSeconds, AuthService.Profile user) {}

    private final AuthService auth;
    private final SeatRushProperties props;

    @PostMapping("/register")
    ResponseEntity<SessionResponse> register(@Valid @RequestBody RegisterRequest body, HttpServletRequest http) {
        return respond(HttpStatus.CREATED, auth.register(body.email(), body.password(), body.fullName(), http.getRemoteAddr()));
    }

    @PostMapping("/login")
    ResponseEntity<SessionResponse> login(@Valid @RequestBody LoginRequest body, HttpServletRequest http) {
        return respond(HttpStatus.OK, auth.login(body.email(), body.password(), http.getRemoteAddr()));
    }

    @PostMapping("/refresh")
    ResponseEntity<SessionResponse> refresh(@CookieValue(name = COOKIE, required = false) String token,
                                            @RequestHeader(name = "X-Requested-With", required = false) String marker) {
        requireMarker(marker);
        if (token == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Sign in to continue");
        }
        return respond(HttpStatus.OK, auth.refresh(token));
    }

    @PostMapping("/logout")
    ResponseEntity<Void> logout(@CookieValue(name = COOKIE, required = false) String token,
                                @RequestHeader(name = "X-Requested-With", required = false) String marker) {
        requireMarker(marker);
        if (token != null) {
            auth.logout(token);
        }
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).build();
    }

    @GetMapping("/me")
    AuthService.Profile me() {
        return auth.profile(CurrentUser.id());
    }

    @PatchMapping("/me")
    AuthService.Profile rename(@Valid @RequestBody ProfileRequest body) {
        return auth.rename(CurrentUser.id(), body.fullName());
    }

    /** Cross-site forms cannot send custom headers, so this blocks CSRF on the cookie-authenticated endpoints. */
    private static void requireMarker(String marker) {
        if (!"seatrush".equals(marker)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "CSRF", "Missing request marker");
        }
    }

    private ResponseEntity<SessionResponse> respond(HttpStatus status, AuthService.Session s) {
        return ResponseEntity.status(status)
                .header(HttpHeaders.SET_COOKIE, cookie(s.refreshToken(), props.auth().refreshTtl()))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new SessionResponse(s.accessToken(), s.expiresInSeconds(), s.user()));
    }

    private String cookie(String value, Duration ttl) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(props.auth().secureCookies())
                .sameSite("Strict").path("/api/auth").maxAge(ttl).build().toString();
    }
}
