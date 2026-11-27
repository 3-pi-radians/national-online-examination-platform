package org.noep.sa1.notification;

import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationTemplateRepository extends JpaRepository<NotificationTemplate, NotificationTemplate.Key> {
}
