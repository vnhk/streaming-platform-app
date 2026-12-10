package com.bervan.streamingapp;

import com.bervan.common.user.User;
import com.bervan.filestorage.model.Metadata;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.UUID;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VideoManagerPaginationTest {
    @Test
    void loadsEveryProductionFromStartupOwnerCache() {
        User owner = new User();
        owner.setId(UUID.randomUUID());
        List<Metadata> folders = java.util.stream.IntStream.range(0, 120)
                .mapToObj(i -> {
                    Metadata metadata = new Metadata(UUID.randomUUID(), "/Videos/", "Production %03d".formatted(i), null, true);
                    metadata.setStorageOwner(owner);
                    return metadata;
                })
                .toList();
        VideoManager manager = new VideoManager(null, null, null, null);
        ReflectionTestUtils.setField(manager, "appFolder", "/Videos");
        ReflectionTestUtils.setField(manager, "startupMetadataByOwner", Map.of(owner.getId(), folders));

        assertEquals(120, manager.loadVideosMainDirectories().size());
        assertEquals("Production 000", manager.loadVideosMainDirectories().get(0).getFilename());
    }
}
