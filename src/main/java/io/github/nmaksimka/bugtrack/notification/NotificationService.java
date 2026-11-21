package io.github.nmaksimka.bugtrack.notification;

import io.github.nmaksimka.bugtrack.common.LocalTimes;
import io.github.nmaksimka.bugtrack.common.NotFoundException;
import io.github.nmaksimka.bugtrack.user.User;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Service
public class NotificationService {

    private final NotificationRepository notifications;
    private final ApplicationEventPublisher events;

    public NotificationService(NotificationRepository notifications, ApplicationEventPublisher events) {
        this.notifications = notifications;
        this.events = events;
    }

    @Transactional
    public void notify(Collection<User> recipients, User actor, String text, String link) {
        recipients.stream()
                .distinct()
                .filter(user -> !user.getId().equals(actor.getId()))
                .filter(User::isActive)
                .forEach(user -> {
                    notifications.save(new Notification(user, text, link));
                    events.publishEvent(new NotificationCreated(user.getEmail(), text, link));
                });
    }

    @Transactional(readOnly = true)
    public List<NotificationView> latest(UUID userId) {
        return notifications.findTop50ByRecipientIdOrderByCreatedAtDesc(userId).stream()
                .map(n -> new NotificationView(n.getId(), n.getText(), n.getLink(), n.isRead(),
                        LocalTimes.of(n.getCreatedAt())))
                .toList();
    }

    @Transactional
    public String open(UUID userId, UUID notificationId) {
        Notification notification = notifications.findByIdAndRecipientId(notificationId, userId)
                .orElseThrow(() -> new NotFoundException("Уведомление не найдено"));
        notification.markRead();
        return notification.getLink();
    }

    @Transactional
    public void markAllRead(UUID userId) {
        notifications.markAllRead(userId);
    }

    public record NotificationView(UUID id, String text, String link, boolean read, LocalDateTime createdAt) {
    }
}
