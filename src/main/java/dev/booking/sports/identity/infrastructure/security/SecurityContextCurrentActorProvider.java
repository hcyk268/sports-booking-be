package dev.booking.sports.identity.infrastructure.security;

import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import dev.booking.sports.identity.publicapi.CurrentActor;
import dev.booking.sports.identity.publicapi.CurrentActorProvider;

@Component
public class SecurityContextCurrentActorProvider implements CurrentActorProvider {
    @Override
    public Optional<CurrentActor> currentActor() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof AuthPrincipal principal)) {
            return Optional.empty();
        }
        return Optional.of(new CurrentActor(principal.userId(), authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority).collect(Collectors.toSet())));
    }
}
