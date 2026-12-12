package dev.booking.sports.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class SecurityContextCurrentActorProviderTest {
    private final SecurityContextCurrentActorProvider provider = new SecurityContextCurrentActorProvider();

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test
    void ignoresAnonymousAndUnverifiedPrincipals() {
        assertThat(provider.currentActor()).isEmpty();
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated("claimed-user-id", null,
                        List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
        assertThat(provider.currentActor()).isEmpty();
        var principal = new AuthPrincipal(UUID.randomUUID(), "private@example.test", "jti", Set.of("CUSTOMER"), Set.of());
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.unauthenticated(principal, null));
        assertThat(provider.currentActor()).isEmpty();
    }

    @Test
    void snapshotsOnlyVerifiedIdAndGrantedAuthorities() {
        var id = UUID.randomUUID();
        var principal = new AuthPrincipal(id, "private@example.test", "secret-jti", Set.of("CUSTOMER"), Set.of());
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null,
                List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER"))));
        var actor = provider.currentActor().orElseThrow();
        assertThat(actor.userId()).isEqualTo(id);
        assertThat(actor.isCustomer()).isTrue();
        assertThat(actor.toString()).doesNotContain("private@example.test", "secret-jti");
        SecurityContextHolder.clearContext();
        assertThat(provider.currentActor()).isEmpty();
        assertThat(actor.isCustomer()).isTrue();
    }
}
