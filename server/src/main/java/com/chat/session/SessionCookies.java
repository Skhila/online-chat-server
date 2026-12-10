package com.chat.session;

import com.chat.common.ChatProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/** Builds and reads the {@code sid} cookie: HttpOnly, SameSite=Lax, Path=/, Secure only over HTTPS. */
@Component
public class SessionCookies {

    public static final String NAME = "sid";

    private final ChatProperties props;

    public SessionCookies(ChatProperties props) {
        this.props = props;
    }

    /** Persistent cookies carry Max-Age = session TTL; otherwise it is a browser-session cookie. */
    public ResponseCookie issue(String token, boolean persistent, boolean secure) {
        ResponseCookie.ResponseCookieBuilder b = base(token, secure);
        if (persistent) {
            b.maxAge(props.sessionTtl());
        }
        return b.build();
    }

    public ResponseCookie clear(boolean secure) {
        return base("", secure).maxAge(0).build();
    }

    public static Optional<String> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie c : cookies) {
            if (NAME.equals(c.getName())) {
                return Optional.ofNullable(c.getValue());
            }
        }
        return Optional.empty();
    }

    private static ResponseCookie.ResponseCookieBuilder base(String value, boolean secure) {
        return ResponseCookie.from(NAME, value).path("/").httpOnly(true).sameSite("Lax").secure(secure);
    }
}
