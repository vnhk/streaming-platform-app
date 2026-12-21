package com.bervan.streamingapp;

import com.bervan.filestorage.model.BervanMockMultiPartFile;
import com.bervan.filestorage.model.Metadata;
import com.bervan.filestorage.service.FileDiskStorageService;
import com.bervan.filestorage.service.FileServiceManager;
import com.bervan.logging.JsonLogger;
import com.bervan.streamingapp.config.OwnerScopedProductionMap;
import com.bervan.streamingapp.config.ProductionData;
import com.bervan.streamingapp.config.StreamingConfigLoader;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Service
public class StreamingAdminService {
    private final JsonLogger log = JsonLogger.getLogger(getClass(), "streaming");
    private final FileServiceManager fileServiceManager;
    private final FileDiskStorageService fileDiskStorageService;
    private final VideoManager videoManager;
    private final StreamingConfigLoader streamingConfigLoader;
    private final OpenAiPosterSearchService openAiPosterSearchService;

    public StreamingAdminService(FileServiceManager fileServiceManager,
                                 FileDiskStorageService fileDiskStorageService,
                                 VideoManager videoManager,
                                 StreamingConfigLoader streamingConfigLoader,
                                 OpenAiPosterSearchService openAiPosterSearchService) {
        this.fileServiceManager = fileServiceManager;
        this.fileDiskStorageService = fileDiskStorageService;
        this.videoManager = videoManager;
        this.streamingConfigLoader = streamingConfigLoader;
        this.openAiPosterSearchService = openAiPosterSearchService;
    }

    public void createProduction(String name, String type, String videoFormat, String description,
                                  Double rating, Integer yearStart, Integer yearEnd, String country,
                                  String categories, String tags,
                                  byte[] posterBytes, String posterFilename) throws Exception {
        String rootPath = videoManager.getAppFolder() + File.separator;

        fileServiceManager.createEmptyDirectory(rootPath, name);
        log.info("Created production folder: {}", name);

        String productionPath = rootPath + name + File.separator;
        String detailsJson = buildDetailsJson(name, type, videoFormat, description, rating, yearStart, yearEnd, country, categories, tags);
        InputStream jsonStream = new ByteArrayInputStream(detailsJson.getBytes(StandardCharsets.UTF_8));
        BervanMockMultiPartFile jsonFile = new BervanMockMultiPartFile("details.json", "details.json", "application/json", jsonStream);
        fileServiceManager.save(jsonFile, "", productionPath);
        log.info("Saved details.json for production: {}", name);

        if (posterBytes != null && posterBytes.length > 0) {
            String filename = resolveImageFilename(posterFilename);
            InputStream posterStream = new ByteArrayInputStream(posterBytes);
            BervanMockMultiPartFile posterFile = new BervanMockMultiPartFile(filename, filename, "image/jpeg", posterStream);
            fileServiceManager.save(posterFile, "", productionPath);
            log.info("Saved poster for production: {}", name);
        }
    }

    public void createSeason(String productionName, int seasonNumber) {
        String productionPath = videoManager.getAppFolder() + File.separator + productionName + File.separator;
        fileServiceManager.createEmptyDirectory(productionPath, "Season " + seasonNumber);
        log.info("Created Season {} for production: {}", seasonNumber, productionName);
    }

    public void addEpisodeMP4(String productionName, int seasonNumber, int episodeNumber,
                               InputStream videoStream, String videoFilename) throws Exception {
        String seasonPath = videoManager.getAppFolder() + File.separator + productionName + File.separator
                + "Season " + seasonNumber + File.separator;
        String episodeFolderName = String.format("S%02dE%02d", seasonNumber, episodeNumber);

        fileServiceManager.createEmptyDirectory(seasonPath, episodeFolderName);
        log.info("Created episode folder {} in season {}", episodeFolderName, seasonNumber);

        String episodePath = seasonPath + episodeFolderName + File.separator;
        BervanMockMultiPartFile videoFile = new BervanMockMultiPartFile(videoFilename, videoFilename, "video/mp4", videoStream);
        fileServiceManager.save(videoFile, "", episodePath);
        log.info("Saved episode video {} in {}", videoFilename, episodePath);
    }

    public void addEpisodeHLS(String productionName, int seasonNumber,
                               InputStream zipStream, String zipFilename) throws Exception {
        String seasonPath = videoManager.getAppFolder() + File.separator + productionName + File.separator
                + "Season " + seasonNumber + File.separator;
        BervanMockMultiPartFile zipFile = new BervanMockMultiPartFile(zipFilename, zipFilename, "application/zip", zipStream);
        fileServiceManager.saveAndExtractZip(zipFile, "", seasonPath);
        log.info("Extracted HLS ZIP {} to season {}", zipFilename, seasonNumber);
    }

    public void addMovieVideoMP4(String productionName, InputStream videoStream, String videoFilename) throws Exception {
        String productionPath = videoManager.getAppFolder() + File.separator + productionName + File.separator;
        BervanMockMultiPartFile videoFile = new BervanMockMultiPartFile(videoFilename, videoFilename, "video/mp4", videoStream);
        fileServiceManager.save(videoFile, "", productionPath);
        log.info("Saved movie video {} for production: {}", videoFilename, productionName);
    }

    public void addPoster(String productionName, InputStream posterStream, String posterFilename,
                          OwnerScopedProductionMap streamingProductionData) throws Exception {
        String productionPath = resolveProductionPath(productionName, streamingProductionData);

        // Clean up any existing poster files in DB
        try {
            Set<Metadata> existingFiles = fileServiceManager.loadByPath(productionPath);
            if (existingFiles != null) {
                for (Metadata file : existingFiles) {
                    if ("poster.jpg".equalsIgnoreCase(file.getFilename())
                            || "poster.png".equalsIgnoreCase(file.getFilename())
                            || "poster.jpeg".equalsIgnoreCase(file.getFilename())) {
                        fileServiceManager.delete(file);
                        log.info("Deleted existing poster {} for production: {}", file.getFilename(), productionName);
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Could not check/delete old poster in {}: {}", productionPath, e.getMessage());
        }

        // Clean up any existing poster files on disk to prevent FileDiskStorageService from creating poster(1).jpg
        try {
            Path diskPath = fileDiskStorageService.getFile(productionPath);
            Files.deleteIfExists(diskPath.resolve("poster.jpg"));
            Files.deleteIfExists(diskPath.resolve("poster.png"));
            Files.deleteIfExists(diskPath.resolve("poster.jpeg"));
        } catch (Exception e) {
            log.warn("Could not delete old poster on disk in {}: {}", productionPath, e.getMessage());
        }

        String filename = resolveImageFilename(posterFilename);
        String contentType = filename.endsWith(".jpg") ? "image/jpeg" : "image/png";
        byte[] posterBytes = posterStream.readAllBytes();
        BervanMockMultiPartFile posterFile = new BervanMockMultiPartFile(filename, filename, contentType, posterBytes);
        fileServiceManager.save(posterFile, "", productionPath, true);
        log.info("Saved poster {} for production: {}", filename, productionName);
    }

    public List<OpenAiPosterSearchService.PosterCandidate> findPosters(
            String productionName, OwnerScopedProductionMap productions) throws JsonProcessingException {
        ProductionData production = productions.get(productionName);
        return openAiPosterSearchService.findPosters(productionName,
                production == null ? null : production.getProductionDetails());
    }

    public void savePosterByUrl(String productionName, String imageUrl, boolean replaceExisting,
                                OwnerScopedProductionMap streamingProductionData) throws Exception {
        String productionPath = resolveProductionPath(productionName, streamingProductionData);
        boolean posterExists = false;
        Set<Metadata> files = fileServiceManager.loadByPath(productionPath);
        if (files != null) {
            posterExists = files.stream().anyMatch(file -> isPosterFilename(file.getFilename()));
        }
        log.info("Poster save production='{}' folder={} exists={} replace={}", productionName, productionPath,
                posterExists, replaceExisting);
        if (posterExists && !replaceExisting) {
            throw new PosterAlreadyExistsException();
        }

        byte[] posterBytes = openAiPosterSearchService.downloadImage(imageUrl);
        addPoster(productionName, new ByteArrayInputStream(posterBytes), "poster.jpg", streamingProductionData);
        reloadProduction(productionName, streamingProductionData);
        ProductionData updated = streamingProductionData.get(productionName);
        log.info("Poster saved production='{}' bytes={} cached={}", productionName, posterBytes.length,
                updated != null && updated.getBase64PosterSrc() != null && !updated.getBase64PosterSrc().isBlank());
    }

    private String resolveProductionPath(String productionName, OwnerScopedProductionMap streamingProductionData) {
        ProductionData productionData = streamingProductionData == null ? null : streamingProductionData.get(productionName);
        Metadata mainFolder = productionData == null ? null : productionData.getMainFolder();
        if (mainFolder == null || mainFolder.getPath() == null || mainFolder.getFilename() == null) {
            throw new IllegalStateException("Production folder metadata is unavailable for " + productionName);
        }
        return mainFolder.getPath() + mainFolder.getFilename() + File.separator;
    }

    private boolean isPosterFilename(String filename) {
        return "poster.jpg".equalsIgnoreCase(filename)
                || "poster.jpeg".equalsIgnoreCase(filename)
                || "poster.png".equalsIgnoreCase(filename);
    }

    public static class PosterAlreadyExistsException extends RuntimeException {
    }

    public void addSubtitlesFromZip(String productionName, InputStream zipStream) throws Exception {
        Pattern subtitlePattern = Pattern.compile("(?i)s(\\d+)e(\\d+)");

        try (ZipInputStream zis = new ZipInputStream(zipStream)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    zis.closeEntry();
                    continue;
                }
                String entryName = entry.getName();
                String filename = java.nio.file.Path.of(entryName).getFileName().toString();
                if (!filename.endsWith(".srt") && !filename.endsWith(".vtt")) {
                    zis.closeEntry();
                    continue;
                }

                Matcher matcher = subtitlePattern.matcher(filename);
                if (!matcher.find()) {
                    log.warn("Could not parse season/episode from subtitle filename: {}", filename);
                    zis.closeEntry();
                    continue;
                }

                int season = Integer.parseInt(matcher.group(1));
                int episode = Integer.parseInt(matcher.group(2));
                String episodeFolderName = String.format("S%02dE%02d", season, episode);
                String targetPath = videoManager.getAppFolder() + File.separator + productionName
                        + File.separator + "Season " + season
                        + File.separator + episodeFolderName + File.separator;

                byte[] fileBytes = zis.readAllBytes();
                BervanMockMultiPartFile subtitleFile = new BervanMockMultiPartFile(
                        filename, filename, "text/plain", new ByteArrayInputStream(fileBytes));
                fileServiceManager.save(subtitleFile, "", targetPath);
                log.info("Saved subtitle {} to {}", filename, targetPath);

                zis.closeEntry();
            }
        }
    }

    public void reloadConfig(OwnerScopedProductionMap streamingProductionData) {
        OwnerScopedProductionMap newData = streamingConfigLoader.loadProductionData(false);
        streamingProductionData.replaceAllOwnersFrom(newData);
        log.info("Config reloaded, productions count: {}", streamingProductionData.size());
    }

    public void reloadProduction(String productionName, OwnerScopedProductionMap streamingProductionData) {
        log.info("Reloading production: {}", productionName);
        long start = System.currentTimeMillis();

        Metadata mainFolder = null;
        ProductionData existing = streamingProductionData.get(productionName);
        if (existing != null && existing.getMainFolder() != null) {
            mainFolder = existing.getMainFolder();
        }

        if (mainFolder == null) {
            Optional<Metadata> opt = videoManager.loadVideoMainDirectory(productionName);
            if (opt.isPresent()) {
                mainFolder = opt.get();
            }
        }

        if (mainFolder == null) {
            List<Metadata> allDirs = videoManager.loadVideosMainDirectories();
            for (Metadata dir : allDirs) {
                if (dir.getFilename().equalsIgnoreCase(productionName)) {
                    mainFolder = dir;
                    break;
                }
            }
        }

        if (mainFolder == null) {
            log.warn("Could not find main folder for production: {}, falling back to full reload", productionName);
            reloadConfig(streamingProductionData);
            return;
        }

        ProductionData updatedData = streamingConfigLoader.loadSingleProduction(mainFolder);
        if (updatedData != null && updatedData.getProductionName() != null) {
            if (!updatedData.getProductionName().equals(productionName)) {
                streamingProductionData.remove(productionName);
            }
            streamingProductionData.put(updatedData.getProductionName(), updatedData);
            log.info("Reloaded production {} in {} ms", updatedData.getProductionName(), System.currentTimeMillis() - start);
        } else {
            log.warn("Failed to load production data for: {}", productionName);
        }
    }

    private String resolveImageFilename(String posterFilename) {
        if (posterFilename != null && (posterFilename.toLowerCase().endsWith(".jpg")
                || posterFilename.toLowerCase().endsWith(".jpeg"))) {
            return "poster.jpg";
        }
        return "poster.png";
    }

    private String buildDetailsJson(String name, String type, String videoFormat, String description,
                                     Double rating, Integer yearStart, Integer yearEnd,
                                     String country, String categories, String tags) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"name\": \"").append(escapeJson(name)).append("\",\n");
        sb.append("  \"description\": \"").append(escapeJson(description != null ? description : "")).append("\",\n");
        sb.append("  \"type\": \"").append(escapeJson(type != null ? type : "movie")).append("\",\n");
        sb.append("  \"videoFormat\": \"").append(escapeJson(videoFormat != null ? videoFormat : "mp4")).append("\",\n");
        if (rating != null) {
            sb.append("  \"rating\": ").append(rating).append(",\n");
        }
        if (yearStart != null) {
            sb.append("  \"releaseYearStart\": ").append(yearStart).append(",\n");
        }
        if (yearEnd != null) {
            sb.append("  \"releaseYearEnd\": ").append(yearEnd).append(",\n");
        }
        if (country != null && !country.isBlank()) {
            sb.append("  \"country\": \"").append(escapeJson(country)).append("\",\n");
        }
        sb.append("  \"categories\": [");
        if (categories != null && !categories.isBlank()) {
            String[] catArr = categories.split(",");
            for (int i = 0; i < catArr.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append("\"").append(escapeJson(catArr[i].trim())).append("\"");
            }
        }
        sb.append("],\n");
        sb.append("  \"tags\": [");
        if (tags != null && !tags.isBlank()) {
            String[] tagArr = tags.split(",");
            for (int i = 0; i < tagArr.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append("\"").append(escapeJson(tagArr[i].trim())).append("\"");
            }
        }
        sb.append("]\n");
        sb.append("}");
        return sb.toString();
    }

    private String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
