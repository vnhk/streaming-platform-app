package com.bervan.streamingapp;

import com.bervan.common.service.OpenAIService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class OpenAiPosterSearchService {
    private static final Pattern POSTER_URL = Pattern.compile(
            "https://m\\.media-amazon\\.com/images/[^\\s\\\"'<>]+?\\.jpg(?:\\?[^\\s\\\"'<>]*)?");
    private static final int MAX_IMAGE_BYTES = 10 * 1024 * 1024;

    @Value("${openai.api.key:}")
    private String apiKey;

    private final OpenAIService openAIService = new OpenAIService(
            "Find a direct poster image URL using web search and return only the requested result.");
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public String findPosterUrl(String title) throws Exception {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("OpenAI API key is not configured");
        }

        String prompt = "Search the web for the official IMDb poster image for the TV series or movie titled: "
                + title + ". Return exactly one direct HTTPS JPEG image URL hosted on m.media-amazon.com, "
                + "taken from an IMDb poster result. If no direct poster JPEG URL is found, return NONE. "
                + "Do not return a page URL or an image from another site.";
        String content = openAIService.askAIWithWebSearch(prompt, OpenAIService.GPT_5_SEARCH_API, apiKey);
        if (content == null || content.isBlank()) return null;
        content = content.replace("\\/", "/");
        Matcher matcher = POSTER_URL.matcher(content);
        return matcher.find() ? matcher.group() : null;
    }

    public byte[] downloadPoster(String imageUrl) throws Exception {
        URI uri = URI.create(imageUrl);
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || !"m.media-amazon.com".equalsIgnoreCase(uri.getHost())
                || uri.getPath() == null || !uri.getPath().toLowerCase().endsWith(".jpg")) {
            throw new IllegalArgumentException("Poster URL must be a JPEG hosted on m.media-amazon.com");
        }

        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(30))
                .header("Accept", "image/jpeg")
                .GET()
                .build();
        HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Poster download failed with HTTP " + response.statusCode());
        }
        byte[] bytes = response.body();
        if (bytes.length < 4 || bytes.length > MAX_IMAGE_BYTES
                || (bytes[0] & 0xff) != 0xff || (bytes[1] & 0xff) != 0xd8) {
            throw new IllegalStateException("The selected poster is not a valid JPEG or exceeds the size limit");
        }
        return bytes;
    }
}
