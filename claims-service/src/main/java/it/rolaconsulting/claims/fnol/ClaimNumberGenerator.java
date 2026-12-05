package it.rolaconsulting.claims.fnol;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Year;
import org.springframework.stereotype.Component;

/**
 * Claim numbers like {@code CLM-2026-48213507}.
 *
 * <p>Random rather than sequential so the API stays stateless. Collisions are negligible for a demo;
 * a real system would take the number from the claims database sequence.
 */
@Component
class ClaimNumberGenerator {

    private final SecureRandom random = new SecureRandom();
    private final Clock clock;

    ClaimNumberGenerator(Clock clock) {
        this.clock = clock;
    }

    String next() {
        return "CLM-%d-%08d".formatted(Year.now(clock).getValue(), random.nextInt(100_000_000));
    }
}
