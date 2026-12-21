package com.bervan.streamingapp;

import com.bervan.streamingapp.config.OwnerScopedProductionMap;
import com.bervan.streamingapp.config.ProductionData;
import com.bervan.streamingapp.config.ProductionDetails;
import com.bervan.streamingapp.config.structure.BaseRootProductionStructure;
import com.bervan.streamingapp.config.structure.EpisodeStructure;
import com.bervan.streamingapp.config.structure.MovieBaseRootProductionStructure;
import com.bervan.streamingapp.config.structure.TvSeriesBaseRootProductionStructure;
import com.bervan.streamingapp.config.structure.SeasonStructure;
import com.bervan.common.user.User;
import com.bervan.filestorage.model.Metadata;
import com.bervan.logging.JsonLogger;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/streaming/productions")
public class ProductionsApiController {

    private final JsonLogger log = JsonLogger.getLogger(getClass(), "streaming");
    private final OwnerScopedProductionMap streamingProductionData;
    private final VideoManager videoManager;

    public ProductionsApiController(OwnerScopedProductionMap streamingProductionData, VideoManager videoManager) {

        if (streamingProductionData == null) {
            throw new RuntimeException("Streaming production data did not initialize correctly.");
        }

        this.streamingProductionData = streamingProductionData;
        this.videoManager = videoManager;
    }

    // ---- DTOs ----

    @GetMapping
    public ResponseEntity<List<ProductionSummaryDto>> listProductions() {
        List<ProductionSummaryDto> result = streamingProductionData.values().stream()
                .map(this::toSummaryDto)
                .sorted(Comparator.comparing(
                        p -> p.title() != null ? p.title().toLowerCase() : "",
                        Comparator.nullsLast(Comparator.naturalOrder())
                ))
                .collect(Collectors.toList());
        return ResponseEntity.ok(result);
    }

    @GetMapping("/{name}")
    public ResponseEntity<ProductionDetailsDto> getProduction(@PathVariable String name) {
        ProductionData pd = streamingProductionData.get(name);
        if (pd == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(toDetailsDto(pd));
    }

    @GetMapping("/{name}/poster")
    public ResponseEntity<byte[]> getPoster(@PathVariable String name, @AuthenticationPrincipal User user) {
        UUID ownerId = user != null ? user.getId() : null;
        log.debug("Poster requested for production '{}' by storage owner {}", name, ownerId);

        ProductionData pd = streamingProductionData.get(name);
        if (pd == null) {
            log.warn("No production data found for poster request: production='{}', storage owner={}", name, ownerId);
            return ResponseEntity.notFound().build();
        }

        String posterSrc = pd.getBase64PosterSrc();
        if (posterSrc == null || posterSrc.isBlank()) {
            log.warn("No poster data available for production '{}' and storage owner {}", name, ownerId);
            return ResponseEntity.notFound().build();
        }

        try {
            String b64 = posterSrc.trim();
            String contentType = "image/jpeg";
            String data;

            if (b64.startsWith("data:")) {
                int comma = b64.indexOf(',');
                String header = b64.substring(5, comma);
                contentType = header.split(";")[0];
                data = b64.substring(comma + 1);
            } else {
                data = b64;
            }

            byte[] bytes = Base64.getDecoder().decode(data);
            log.debug("Returning poster for production '{}': contentType={}, bytes={}",
                    name, contentType, bytes.length);
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(contentType))
                    .header("Cache-Control", "no-cache, must-revalidate")
                    .body(bytes);
        } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
            log.error("Could not decode poster for production '{}' and storage owner {}: {}",
                    name, ownerId, e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }
    }

    @GetMapping("/{name}/video/{videoFolderId}")
    public ResponseEntity<VideoInfoDto> getVideoInfo(@PathVariable String name, @PathVariable String videoFolderId,
                                                     @AuthenticationPrincipal User user) {
        ProductionData pd = streamingProductionData.get(name);
        if (pd == null) return ResponseEntity.notFound().build();

        ProductionDetails details = pd.getProductionDetails();
        if (details == null) return ResponseEntity.notFound().build();

        BaseRootProductionStructure structure = pd.getProductionStructure();
        if (structure == null) return ResponseEntity.notFound().build();

        String videoFormat = details.getVideoFormat() != null ? details.getVideoFormat().name() : "MP4";
        String videoUrl;
        if ("HLS".equals(videoFormat)) {
            videoUrl = "/storage/videos/hls/" + videoFolderId + "/master.m3u8";
        } else {
            videoUrl = "/storage/videos/video-folder/" + videoFolderId;
        }

        String videoName = null;
        if (structure instanceof TvSeriesBaseRootProductionStructure tvSeries) {
            for (SeasonStructure season : tvSeries.getSeasons()) {
                for (EpisodeStructure ep : season.getEpisodes()) {
                    if (ep.getEpisodeFolder().getId().toString().equals(videoFolderId)) {
                        videoName = ep.getEpisodeFolder().getFilename();
                        break;
                    }
                }
                if (videoName != null) break;
            }
        } else if (structure instanceof MovieBaseRootProductionStructure movie) {
            for (Metadata m : movie.getVideosFolders()) {
                if (m.getId().toString().equals(videoFolderId)) {
                    videoName = m.getFilename();
                    break;
                }
            }
        }

        List<Metadata> videoFolderMeta = videoManager.loadById(videoFolderId);
        List<String> availableSubtitles = new ArrayList<>();
        Map<String, String> subtitleUrls = new LinkedHashMap<>();
        if (!videoFolderMeta.isEmpty()) {
            Set<String> subs = videoManager.availableSubtitles(videoFolderMeta.get(0));
            for (String lang : subs) {
                availableSubtitles.add(lang);
                subtitleUrls.put(lang, "/storage/videos/subtitles/" + videoFolderId + "/" + lang);
            }
        }

        Optional<Metadata> nextVideo = videoManager.getNextVideoWithCrossSeasonSupport(videoFolderId, pd);
        Optional<Metadata> prevVideo = videoManager.getPrevVideoWithCrossSeasonSupport(videoFolderId, pd);

        double watchProgress = user != null
                ? videoManager.getOrCreateWatchDetails(user.getId().toString(), videoFolderId).getCurrentVideoTime()
                : 0.0;

        return ResponseEntity.ok(new VideoInfoDto(
                name,
                videoFolderId,
                videoName != null ? videoName : videoFolderId,
                videoFormat,
                videoUrl,
                availableSubtitles,
                subtitleUrls,
                watchProgress,
                nextVideo.map(m -> m.getId().toString()).orElse(null),
                prevVideo.map(m -> m.getId().toString()).orElse(null)
        ));
    }

    private ProductionSummaryDto toSummaryDto(ProductionData pd) {
        ProductionDetails d = pd.getProductionDetails();
        if (d == null) {
            return new ProductionSummaryDto(
                    pd.getProductionName(), pd.getProductionName(),
                    null, null, null, null, null,
                    List.of(), List.of(), List.of(), null,
                    "/api/streaming/productions/" + pd.getProductionName() + "/poster",
                    false,
                    "MP4"
            );
        }
        return new ProductionSummaryDto(
                pd.getProductionName(),
                d.getName(),
                d.getType() != null ? d.getType().name() : null,
                d.getDescription(),
                d.getRating(),
                d.getReleaseYearStart(),
                d.getReleaseYearEnd(),
                d.getCategories() != null ? d.getCategories() : List.of(),
                d.getTags() != null ? d.getTags() : List.of(),
                d.getAudioLang() != null ? d.getAudioLang() : List.of(),
                d.getCountry(),
                "/api/streaming/productions/" + pd.getProductionName() + "/poster",
                pd.getBase64PosterSrc() != null && !pd.getBase64PosterSrc().isBlank(),
                d.getVideoFormat() != null ? d.getVideoFormat().name() : "MP4"
        );
    }

    // ---- Endpoints ----

    private ProductionDetailsDto toDetailsDto(ProductionData pd) {
        ProductionSummaryDto summary = toSummaryDto(pd);
        BaseRootProductionStructure structure = pd.getProductionStructure();
        if (structure == null) {
            return new ProductionDetailsDto(summary, null, null);
        }

        if (structure instanceof TvSeriesBaseRootProductionStructure tvSeries) {
            List<SeasonDto> seasons = tvSeries.getSeasons().stream()
                    .map(season -> new SeasonDto(
                            season.getMetadataName(),
                            season.getEpisodes().stream()
                                    .map(ep -> new EpisodeDto(
                                            ep.getEpisodeFolder().getId().toString(),
                                            ep.getEpisodeFolder().getFilename()
                                    ))
                                    .collect(Collectors.toList())
                    ))
                    .collect(Collectors.toList());
            return new ProductionDetailsDto(summary, seasons, null);

        } else if (structure instanceof MovieBaseRootProductionStructure movie) {
            List<EpisodeDto> episodes = movie.getVideosFolders().stream()
                    .map(m -> new EpisodeDto(m.getId().toString(), m.getFilename()))
                    .collect(Collectors.toList());
            return new ProductionDetailsDto(summary, null, episodes);
        }

        return new ProductionDetailsDto(summary, null, null);
    }

    public record EpisodeDto(String id, String name) {
    }

    public record SeasonDto(String name, List<EpisodeDto> episodes) {
    }

    public record ProductionSummaryDto(
            String productionName,
            String title,
            String type,
            String description,
            Double rating,
            Integer releaseYearStart,
            Integer releaseYearEnd,
            List<String> categories,
            List<String> tags,
            List<String> audioLang,
            String country,
            String posterUrl,
            boolean hasPoster,
            String videoFormat
    ) {
    }

    // ---- Mapping helpers ----

    public record ProductionDetailsDto(
            ProductionSummaryDto summary,
            List<SeasonDto> seasons,
            List<EpisodeDto> episodes
    ) {
    }

    public record VideoInfoDto(
            String productionName,
            String videoFolderId,
            String videoName,
            String videoFormat,
            String videoUrl,
            List<String> availableSubtitles,
            Map<String, String> subtitleUrls,
            double watchProgress,
            String nextEpisodeId,
            String prevEpisodeId
    ) {
    }
}
