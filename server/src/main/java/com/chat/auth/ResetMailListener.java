package com.chat.auth;

import com.chat.common.ChatProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class ResetMailListener {

    private static final Logger log = LoggerFactory.getLogger(ResetMailListener.class);

    private final JavaMailSender mailSender;
    private final ChatProperties props;

    public ResetMailListener(JavaMailSender mailSender, ChatProperties props) {
        this.mailSender = mailSender;
        this.props = props;
    }

    /**
     * Async so response timing cannot reveal whether the address is registered. Failures never reach the caller.
     * Runs on the bounded async pool; when it is saturated the mail is dropped (logged), never queued unboundedly.
     */
    @Async(com.chat.config.AsyncSchedulingConfig.ASYNC_EXECUTOR)
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void send(ResetMailRequested event) {
        try {
            SimpleMailMessage msg = new SimpleMailMessage();
            msg.setFrom(props.mailFrom());
            msg.setTo(event.to());
            msg.setSubject("Reset your password");
            msg.setText("We received a request to reset your password.\n\n"
                    + "Open this link to choose a new one (valid for "
                    + props.resetTokenTtl().toMinutes() + " minutes, single use):\n\n"
                    + event.resetUrl() + "\n\n"
                    + "If you did not request this, you can ignore this email.\n");
            mailSender.send(msg);
        } catch (Exception e) {
            // Deliberately logs only the exception type: messages could echo the recipient or URL.
            log.warn("Failed to send password reset mail ({})", e.getClass().getSimpleName());
        }
    }
}
