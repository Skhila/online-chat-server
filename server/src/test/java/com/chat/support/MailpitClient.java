package com.chat.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Minimal Mailpit HTTP API client for tests. */
public final class MailpitClient {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern TOKEN = Pattern.compile("token=([A-Za-z0-9_-]+)");

    private final String api;
    private final HttpClient http = HttpClient.newHttpClient();

    public MailpitClient(String apiBase) {
        this.api = apiBase;
    }

    private String send(String method, String path) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(api + path))
                    .method(method, HttpRequest.BodyPublishers.noBody()).build();
            return http.send(req, HttpResponse.BodyHandlers.ofString()).body();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public void clear() {
        send("DELETE", "/api/v1/messages");
    }

    public int count() {
        try {
            return JSON.readTree(send("GET", "/api/v1/messages")).get("messages").size();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Text body of the latest message addressed to {@code email}, or null when none. */
    public String latestTextTo(String email) {
        try {
            JsonNode messages = JSON.readTree(send("GET", "/api/v1/messages")).get("messages");
            for (JsonNode m : messages) { // newest first
                for (JsonNode to : m.get("To")) {
                    if (email.equalsIgnoreCase(to.get("Address").asText())) {
                        return JSON.readTree(send("GET", "/api/v1/message/" + m.get("ID").asText())).get("Text").asText();
                    }
                }
            }
            return null;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static String extractToken(String text) {
        Matcher m = TOKEN.matcher(text);
        if (!m.find()) {
            throw new AssertionError("no token in mail text");
        }
        return m.group(1);
    }
}
