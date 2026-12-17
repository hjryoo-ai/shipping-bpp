package com.example.bpp.platform.internal.domain;

import com.example.bpp.platform.AuditLog;
import com.example.bpp.platform.internal.persistence.AuditLogRepository;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class DefaultAuditLog implements AuditLog {

    private final AuditLogRepository repository;
    private final Clock clock;

    DefaultAuditLog(AuditLogRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void record(String actor, String action, String entityType, String entityId, Map<String, ?> detail) {
        repository.insert(
                clock.instant(),
                Objects.requireNonNull(actor, "actor"),
                Objects.requireNonNull(action, "action"),
                Objects.requireNonNull(entityType, "entityType"),
                Objects.requireNonNull(entityId, "entityId"),
                Objects.requireNonNull(detail, "detail"));
    }
}
