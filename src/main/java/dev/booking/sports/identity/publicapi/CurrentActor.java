package dev.booking.sports.identity.publicapi;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** A server-side snapshot of the verified authentication; never model-supplied. */
public record CurrentActor(UUID userId, Set<String> authorities) {
    public CurrentActor {
        Objects.requireNonNull(userId);
        authorities = Set.copyOf(authorities);
    }

    public boolean isCustomer() {
        return authorities.contains("ROLE_CUSTOMER");
    }
}
