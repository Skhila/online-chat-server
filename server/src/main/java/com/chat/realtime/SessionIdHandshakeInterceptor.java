package com.chat.realtime;

import com.chat.session.AuthPrincipal;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.core.Authentication;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * Copies the chat session id of the cookie-authenticated upgrade request (SessionAuthFilter) into the WebSocket
 * session attributes. Rejects with 401 when there is no such principal (defence in depth: /ws is authenticated()).
 */
public class SessionIdHandshakeInterceptor implements HandshakeInterceptor {

    public static final String SESSION_ID_ATTRIBUTE = "chat.sessionId";

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
            Map<String, Object> attributes) {
        if (request.getPrincipal() instanceof Authentication auth && auth.getPrincipal() instanceof AuthPrincipal p) {
            attributes.put(SESSION_ID_ATTRIBUTE, p.sessionId());
            return true;
        }
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        return false;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response, WebSocketHandler wsHandler,
            Exception exception) {}
}
