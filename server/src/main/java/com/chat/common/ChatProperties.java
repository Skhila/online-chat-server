package com.chat.common;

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
        @DefaultValue("0 0 3 * * *") String cleanupCron) {}
