package io.github.nmaksimka.bugtrack.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@ConditionalOnProperty(name = "bugtrack.mail-enabled", havingValue = "true", matchIfMissing = true)
public class NotificationMailer {

    private static final Logger log = LoggerFactory.getLogger(NotificationMailer.class);

    private final JavaMailSender mailSender;
    private final String from;
    private final String baseUrl;

    public NotificationMailer(JavaMailSender mailSender,
                              @Value("${bugtrack.mail-from}") String from,
                              @Value("${bugtrack.base-url}") String baseUrl) {
        this.mailSender = mailSender;
        this.from = from;
        this.baseUrl = baseUrl;
    }

    @Async
    @TransactionalEventListener
    public void send(NotificationCreated event) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(event.email());
        message.setSubject("BugTrack: " + event.text());
        message.setText(event.link() == null ? event.text() : event.text() + "\n\n" + baseUrl + event.link());
        try {
            mailSender.send(message);
        } catch (MailException e) {
            log.warn("Письмо для {} не отправлено: {}", event.email(), e.getMessage());
        }
    }
}
