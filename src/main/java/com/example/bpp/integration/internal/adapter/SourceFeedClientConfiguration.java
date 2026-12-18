package com.example.bpp.integration.internal.adapter;

import com.example.bpp.integration.internal.domain.SourceFeedClient;
import com.example.bpp.integration.internal.domain.SourceFeedClients;
import com.example.bpp.integration.internal.domain.SourceSystem;
import com.example.bpp.platform.BppProperties;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** One client per source by {@code bpp.integration.sources.<source>.mode}; none when {@code disabled}. */
@Configuration(proxyBeanMethods = false)
class SourceFeedClientConfiguration {

    @Bean
    SourceFeedClients sourceFeedClients(BppProperties properties, RestClient.Builder restClientBuilder, JsonMapper json) {
        Map<SourceSystem, SourceFeedClient> clients = new EnumMap<>(SourceSystem.class);
        for (SourceSystem source : SourceSystem.values()) {
            BppProperties.Source settings = source.settings(properties);
            switch (settings.mode()) {
                case FILE -> clients.put(source, new FileSourceFeedClient(source, settings.inboxDir(), json));
                case HTTP -> clients.put(source,
                        HttpSourceFeedClient.create(source, settings.baseUrl(), restClientBuilder, json));
                case DISABLED -> { }
            }
        }
        return new SourceFeedClients(clients);
    }
}
