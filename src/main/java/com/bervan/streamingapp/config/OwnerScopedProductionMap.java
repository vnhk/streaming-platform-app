package com.bervan.streamingapp.config;

import com.bervan.common.user.User;
import com.bervan.filestorage.service.FileStorageOwnerService;

import java.util.AbstractMap;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Presents the current storage owner's production cache through the existing Map API. */
public class OwnerScopedProductionMap extends AbstractMap<String, ProductionData> {
    private final FileStorageOwnerService ownerService;
    private final Map<UUID, Map<String, ProductionData>> caches = new ConcurrentHashMap<>();

    public OwnerScopedProductionMap(FileStorageOwnerService ownerService) {
        this.ownerService = ownerService;
    }

    public void putAllForOwner(UUID ownerId, Map<String, ProductionData> productions) {
        caches.put(ownerId, new ConcurrentHashMap<>(productions));
    }

    private Map<String, ProductionData> currentCache() {
        User user = ownerService.currentUser();
        return caches.computeIfAbsent(user.getId(), ignored -> new ConcurrentHashMap<>());
    }

    @Override public ProductionData get(Object key) { return currentCache().get(key); }
    @Override public ProductionData put(String key, ProductionData value) { return currentCache().put(key, value); }
    @Override public ProductionData remove(Object key) { return currentCache().remove(key); }
    @Override public void clear() { currentCache().clear(); }
    @Override public Set<Entry<String, ProductionData>> entrySet() { return currentCache().entrySet(); }
    @Override public Collection<ProductionData> values() { return currentCache().values(); }
}
