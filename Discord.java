package vn.astrax.anti.integration;

import com.google.gson.Gson;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

public final class Discord {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final Map<String, Long> last = new HashMap<>();

    /** Gọi từ main thread; gửi bất đồng bộ. */
    public void send(String url, String key, long minGapSec, String text) {
        if (url == null || !url.startsWith("https://")) return;
        long now = System.currentTimeMillis();
        if (now - last.getOrDefault(key, 0L) < minGapSec * 1000) return;
        last.put(key, now);
        String body = new Gson().toJson(Map.of("content", text.substring(0, Math.min(1900, text.length())),
                "allowed_mentions", Map.of("parse", List.of())));
        http.sendAsync(HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(8)).POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.discarding());
    }
}
