package com.chat.realtime;

import com.chat.common.ChatProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

/**
 * STOMP over plain WebSocket at {@code /ws}. Authentication is the {@code sid} cookie on the HTTP upgrade
 * (SessionAuthFilter; {@code /ws} is authenticated()); there is no token in CONNECT. The only allowed Origin is
 * {@code chat.base-url}.
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    /** Where a tab learns that a session (possibly its own) was revoked. */
    public static final String SESSION_QUEUE = "/queue/session";

    private final ChatProperties props;
    private final WsSessionRegistry registry;

    public WebSocketConfig(ChatProperties props, WsSessionRegistry registry) {
        this.props = props;
        this.registry = registry;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry endpoints) {
        endpoints.addEndpoint("/ws")
                .setAllowedOrigins(props.baseUrl())
                .addInterceptors(new SessionIdHandshakeInterceptor());
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry broker) {
        broker.enableSimpleBroker("/topic", "/queue");
        broker.setApplicationDestinationPrefixes("/app");
        broker.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new StompDestinationGuard(), registry.subscriptionTracker("/user" + SESSION_QUEUE));
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration transport) {
        transport.addDecoratorFactory(registry::decorate);
    }
}
