package com.bervan.streamingapp.config;

import com.bervan.common.user.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class OwnerScopedProductionMapTest {
    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsOnlyTheAuthenticatedOwnersProductions() {
        UUID firstOwnerId = UUID.randomUUID();
        UUID secondOwnerId = UUID.randomUUID();
        ProductionData firstProduction = new ProductionData();
        ProductionData secondProduction = new ProductionData();
        OwnerScopedProductionMap productions = new OwnerScopedProductionMap();
        productions.putAllForOwner(firstOwnerId, Map.of("first", firstProduction));
        productions.putAllForOwner(secondOwnerId, Map.of("second", secondProduction));

        authenticateAs(firstOwnerId);
        assertSame(firstProduction, productions.get("first"));
        assertNull(productions.get("second"));

        authenticateAs(secondOwnerId);
        assertSame(secondProduction, productions.get("second"));
        assertNull(productions.get("first"));
    }

    @Test
    void replacesCachesForAllOwners() {
        UUID firstOwnerId = UUID.randomUUID();
        UUID secondOwnerId = UUID.randomUUID();
        ProductionData oldProduction = new ProductionData();
        ProductionData newProduction = new ProductionData();
        OwnerScopedProductionMap productions = new OwnerScopedProductionMap();
        productions.putAllForOwner(firstOwnerId, Map.of("old", oldProduction));
        productions.putAllForOwner(secondOwnerId, Map.of("old", oldProduction));

        OwnerScopedProductionMap reloadedProductions = new OwnerScopedProductionMap();
        reloadedProductions.putAllForOwner(firstOwnerId, Map.of("new", newProduction));
        productions.replaceAllOwnersFrom(reloadedProductions);

        authenticateAs(firstOwnerId);
        assertSame(newProduction, productions.get("new"));
        assertNull(productions.get("old"));

        authenticateAs(secondOwnerId);
        assertNull(productions.get("old"));
    }

    private void authenticateAs(UUID ownerId) {
        User user = new User();
        user.setId(ownerId);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, "test"));
    }
}
