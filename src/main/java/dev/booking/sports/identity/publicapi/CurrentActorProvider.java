package dev.booking.sports.identity.publicapi;

import java.util.Optional;

public interface CurrentActorProvider {
    Optional<CurrentActor> currentActor();
}
