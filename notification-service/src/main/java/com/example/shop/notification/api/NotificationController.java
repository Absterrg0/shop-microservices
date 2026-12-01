package com.example.shop.notification.api;

import com.example.shop.common.security.AuthenticatedUser;
import com.example.shop.common.web.ApiException;
import com.example.shop.notification.domain.Notification;
import com.example.shop.notification.domain.NotificationRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationRepository notifications;

    public NotificationController(NotificationRepository notifications) {
        this.notifications = notifications;
    }

    @GetMapping("/me")
    List<NotificationResponse> mine(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "20") int limit) {
        AuthenticatedUser user = AuthenticatedUser.from(jwt);
        if (user.id() == null) {
            throw ApiException.forbidden("Only end users have notifications.");
        }
        return notifications.findByUserIdOrderByCreatedAtDesc(user.id(), PageRequest.of(0, Math.clamp(limit, 1, 100)))
                .stream()
                .map(NotificationResponse::from)
                .toList();
    }

    public record NotificationResponse(Long id, UUID orderId, String type, String subject, String body,
            boolean emailed, Instant createdAt) {

        static NotificationResponse from(Notification n) {
            return new NotificationResponse(n.getId(), n.getOrderId(), n.getType(), n.getSubject(), n.getBody(),
                    n.isEmailed(), n.getCreatedAt());
        }
    }
}
