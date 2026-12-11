package com.chat.common;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("chat")
public record ChatProperties(
        @DefaultValue("30d") Duration sessionTtl,
        @DefaultValue("60m") Duration resetTokenTtl,
        @DefaultValue("10") int loginMaxFailures,
        @DefaultValue("15m") Duration loginWindow,
        @DefaultValue("http://localhost:8080") String baseUrl,
        @DefaultValue("no-reply@chat.local") String mailFrom,
        @DefaultValue("0 0 3 * * *") String cleanupCron) {

    public ChatProperties {
        baseUrl = normalizeBaseUrl(baseUrl);
    }

    /**
     * {@code baseUrl} is both the only allowed WebSocket Origin and the prefix of emailed links, so it must be an
     * exact origin: trailing slashes are stripped, and anything but {@code http(s)://host[:port]} fails startup.
     * Null passes through (only unit tests construct the record without it; binding always supplies the default).
     */
    static String normalizeBaseUrl(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.strip();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        URI uri;
        try {
            uri = new URI(s);
        } catch (Exception e) {
            throw invalid(raw);
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                || uri.getHost() == null || uri.getRawUserInfo() != null
                || !(uri.getRawPath() == null || uri.getRawPath().isEmpty())
                || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw invalid(raw);
        }
        return s;
    }

    private static IllegalArgumentException invalid(String raw) {
        return new IllegalArgumentException(
                "chat.base-url (APP_BASE_URL) must be an http(s) origin such as https://chat.example.com, got: " + raw);
    }
}
