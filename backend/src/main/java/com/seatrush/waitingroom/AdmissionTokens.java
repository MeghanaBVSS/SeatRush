package com.seatrush.waitingroom;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.seatrush.common.SeatRushProperties;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

/** Signed, expiring proof of admission, bound to one customer and one event. Uses its own key. */
@Component
class AdmissionTokens {
    private final NimbusJwtEncoder encoder;
    private final NimbusJwtDecoder decoder;

    AdmissionTokens(SeatRushProperties props) {
        SecretKey key = new SecretKeySpec(props.waitingRoom().tokenSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(new JwtTimestampValidator(java.time.Duration.ZERO));
    }

    String issue(UUID eventId, UUID userId, String sessionId, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder().subject(userId.toString()).id(sessionId)
                .claim("evt", eventId.toString()).claim("typ", "admission").expiresAt(expiresAt).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    /** Returns the session id, or null when the token is forged, expired or meant for someone or something else. */
    String verify(String token, UUID eventId, UUID userId) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            Jwt jwt = decoder.decode(token);
            boolean valid = "admission".equals(jwt.getClaimAsString("typ"))
                    && userId.toString().equals(jwt.getSubject())
                    && eventId.toString().equals(jwt.getClaimAsString("evt"));
            return valid ? jwt.getId() : null;
        } catch (JwtException e) {
            return null;
        }
    }
}
