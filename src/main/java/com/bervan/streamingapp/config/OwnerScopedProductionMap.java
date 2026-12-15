package com.bervan.streamingapp.config;

import com.bervan.common.user.User;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.AbstractMap;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Presents the current storage owner's production cache through the existing
 * Map API.
 */
public class OwnerScopedProductionMap extends AbstractMap<String, ProductionData> {
    private volatile Map<UUID, Map<String, ProductionData>> caches = new ConcurrentHashMap<>();

    public void putAllForOwner(UUID ownerId, Map<String, ProductionData> productions) {
        Objects.requireNonNull(ownerId, "ownerId");
        Objects.requireNonNull(productions, "productions");
        caches.put(ownerId, new ConcurrentHashMap<>(productions));
    }

    public void replaceAllOwnersFrom(OwnerScopedProductionMap source) {
        Objects.requireNonNull(source, "source");
        Map<UUID, Map<String, ProductionData>> replacement = new ConcurrentHashMap<>();
        source.caches.forEach((ownerId, productions) ->
                replacement.put(ownerId, new ConcurrentHashMap<>(productions)));
        caches = replacement;
    }

    private Map<String, ProductionData> currentCache() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof User user)) {
            return Map.of();
        }

        return caches.computeIfAbsent(user.getId(), ignored -> new ConcurrentHashMap<>());
    }

    @Override
    public ProductionData get(Object key) {
        return currentCache().get(key);
    }

    @Override
    public ProductionData put(String key, ProductionData value) {
        return currentCache().put(key, value);
    }

    @Override
    public ProductionData remove(Object key) {
        return currentCache().remove(key);
    }

    @Override
    public void clear() {
        currentCache().clear();
    }

    @Override
    public Set<Entry<String, ProductionData>> entrySet() {
        return currentCache().entrySet();
    }

    @Override
    public Collection<ProductionData> values() {
        return currentCache().values();
    }
}
