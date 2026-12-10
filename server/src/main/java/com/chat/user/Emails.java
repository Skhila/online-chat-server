package com.chat.user;

import java.util.Locale;

public final class Emails {
    private Emails() {}

    public static String normalize(String raw) {
        return raw == null ? null : raw.strip().toLowerCase(Locale.ROOT);
    }
}
