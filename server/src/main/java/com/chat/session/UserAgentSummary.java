package com.chat.session;

import java.util.regex.Pattern;

/** Deliberately small User-Agent summary (no library): browser and OS names, "Unknown" otherwise. */
public record UserAgentSummary(String browser, String os) {

    private static final String UNKNOWN = "Unknown";
    private static final Pattern EDGE = Pattern.compile("Edg/");
    private static final Pattern OPERA = Pattern.compile("OPR/");
    private static final Pattern CHROME = Pattern.compile("Chrome/");
    private static final Pattern FIREFOX = Pattern.compile("Firefox/");
    private static final Pattern SAFARI = Pattern.compile("Version/.*Safari");
    private static final Pattern IOS = Pattern.compile("iPhone|iPad");
    private static final Pattern ANDROID = Pattern.compile("Android");
    private static final Pattern LINUX = Pattern.compile("Linux");
    private static final Pattern WINDOWS = Pattern.compile("Windows");
    private static final Pattern MAC = Pattern.compile("Mac OS X|Macintosh");

    public static UserAgentSummary parse(String userAgent) {
        if (userAgent == null) {
            return new UserAgentSummary(UNKNOWN, UNKNOWN);
        }
        String browser = UNKNOWN;
        if (EDGE.matcher(userAgent).find()) browser = "Edge";
        else if (OPERA.matcher(userAgent).find()) browser = "Opera";
        else if (CHROME.matcher(userAgent).find()) browser = "Chrome";
        else if (FIREFOX.matcher(userAgent).find()) browser = "Firefox";
        else if (SAFARI.matcher(userAgent).find()) browser = "Safari";

        String os = UNKNOWN;
        if (IOS.matcher(userAgent).find()) os = "iOS";
        else if (ANDROID.matcher(userAgent).find()) os = "Android";
        else if (LINUX.matcher(userAgent).find()) os = "Linux";
        else if (WINDOWS.matcher(userAgent).find()) os = "Windows";
        else if (MAC.matcher(userAgent).find()) os = "macOS";
        return new UserAgentSummary(browser, os);
    }
}
