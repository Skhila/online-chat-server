package com.chat.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * One "browser" against the real server: java.net.http client with its own cookie jar, CSRF double-submit included.
 */
public final class HttpAuthClient {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final String base;
    private final HttpClient http = HttpClient.newHttpClient();
    private final Map<String, String> cookies = new LinkedHashMap<>();
    private UUID sessionId;

    public HttpAuthClient(int port) {
        this.base = "http://localhost:" + port;
        HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(base + "/api/auth/csrf")).GET());
        expect(r, 204);
    }

    public UUID register(String email, String username, String password) {
        HttpResponse<String> r = post("/api/auth/register", json(Map.of("email", email, "username", username, "password", password)));
        expect(r, 201);
        return UUID.fromString(read(r).get("id").asText());
    }

    /** Signs in (not persistent) and returns the {@code sid} cookie value; {@link #sessionId()} is then set. */
    public String login(String email, String password) {
        HttpResponse<String> r = post("/api/auth/login",
                json(Map.of("email", email, "password", password, "keepSignedIn", false)));
        expect(r, 200);
        sessionId = UUID.fromString(read(r).get("sessionId").asText());
        return sid();
    }

    public void logout() {
        expect(post("/api/auth/logout", ""), 204);
    }

    public HttpResponse<String> delete(String path) {
        return send(HttpRequest.newBuilder(URI.create(base + path)).DELETE());
    }

    public HttpResponse<String> delete(String path, String json) {
        return send(HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .method("DELETE", HttpRequest.BodyPublishers.ofString(json)));
    }

    public HttpResponse<String> post(String path, String json) {
        return send(HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)));
    }

    public String sid() {
        return cookies.get("sid");
    }

    public UUID sessionId() {
        return sessionId;
    }

    public static String json(Object o) {
        try {
            return JSON.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static JsonNode read(HttpResponse<String> r) {
        try {
            return JSON.readTree(r.body());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void expect(HttpResponse<String> r, int status) {
        if (r.statusCode() != status) {
            throw new AssertionError("expected " + status + " but got " + r.statusCode() + ": " + r.body());
        }
    }

    private synchronized HttpResponse<String> send(HttpRequest.Builder b) {
        if (!cookies.isEmpty()) {
            b.header("Cookie", cookies.entrySet().stream()
                    .map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining("; ")));
        }
        String xsrf = cookies.get("XSRF-TOKEN");
        if (xsrf != null) {
            b.header("X-XSRF-TOKEN", xsrf);
        }
        try {
            HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
            r.headers().allValues("Set-Cookie").forEach(this::store);
            return r;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void store(String setCookie) {
        String[] parts = setCookie.split(";");
        String[] nv = parts[0].split("=", 2);
        String name = nv[0].trim();
        String value = nv.length > 1 ? nv[1].trim() : "";
        boolean expired = value.isEmpty();
        for (int i = 1; i < parts.length; i++) {
            if (parts[i].trim().equalsIgnoreCase("Max-Age=0")) {
                expired = true;
            }
        }
        if (expired) {
            cookies.remove(name);
        } else {
            cookies.put(name, value);
        }
    }
}
