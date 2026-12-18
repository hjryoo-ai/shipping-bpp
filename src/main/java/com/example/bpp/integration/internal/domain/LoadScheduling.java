package com.example.bpp.integration.internal.domain;

import com.example.bpp.platform.BppProperties;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Scheduled loads: one cron task per enabled source with {@code bpp.integration.sources.<source>.cron}.
 * Each run submits one job for all feeds of the source, so different sources run at the same time on
 * the job runner's virtual threads ({@code docs/05-integration-batch.md} section 4, "정기 실행").
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class LoadScheduling implements SchedulingConfigurer {

    record Schedule(SourceSystem source, String cron) {}

    private static final Logger log = LoggerFactory.getLogger(LoadScheduling.class);

    private final BppProperties properties;
    private final SourceFeedClients clients;
    private final LoadService loads;

    LoadScheduling(BppProperties properties, SourceFeedClients clients, LoadService loads) {
        this.properties = properties;
        this.clients = clients;
        this.loads = loads;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        for (Schedule schedule : schedules(properties, clients)) {
            log.info("Scheduled loads of {} at '{}'", schedule.source(), schedule.cron());
            registrar.addCronTask(() -> run(schedule.source()), schedule.cron());
        }
    }

    private void run(SourceSystem source) {
        try {
            loads.startScheduled(source);
        } catch (RuntimeException e) {
            log.error("Scheduled load of {} could not be submitted", source, e);
        }
    }

    /** Sources with a cron expression, a client (not disabled) and at least one feed. */
    static List<Schedule> schedules(BppProperties properties, SourceFeedClients clients) {
        List<Schedule> schedules = new ArrayList<>();
        for (SourceSystem source : SourceSystem.values()) {
            String cron = source.settings(properties).cron();
            if (cron != null && !cron.isBlank() && clients.find(source).isPresent() && !source.feeds().isEmpty()) {
                schedules.add(new Schedule(source, cron));
            }
        }
        return List.copyOf(schedules);
    }
}
