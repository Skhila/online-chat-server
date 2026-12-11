package com.chat.realtime;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;

/**
 * Inbound-channel rule: clients never talk to the simple broker directly. SEND is allowed only to application
 * destinations ({@code /app/**}); SUBSCRIBE only through the user prefix ({@code /user/**}, which the server resolves
 * to the subscriber's own queue) or {@code /app/**}. Otherwise a client could subscribe to another socket's resolved
 * queue ({@code /queue/session-user{id}}, ids are guessable) or SEND forged frames to it. M1 has no public topics.
 * A rejection becomes a STOMP ERROR frame, after which the server closes that socket.
 */
final class StompDestinationGuard implements ChannelInterceptor {

    private static final String APP = "/app/";
    private static final String USER = "/user/";

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor acc = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (acc == null || acc.getCommand() == null) {
            return message;
        }
        String destination = acc.getDestination();
        if (acc.getCommand() == StompCommand.SEND && !startsWith(destination, APP)) {
            throw new MessageDeliveryException(message, "SEND is only allowed to /app destinations");
        }
        if (acc.getCommand() == StompCommand.SUBSCRIBE
                && !(startsWith(destination, USER) || startsWith(destination, APP))) {
            throw new MessageDeliveryException(message, "SUBSCRIBE is only allowed to /user or /app destinations");
        }
        return message;
    }

    private static boolean startsWith(String destination, String prefix) {
        return destination != null && destination.startsWith(prefix);
    }
}
