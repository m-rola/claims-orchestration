package it.rolaconsulting.claims.events;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("claims.events")
record EventsProperties(String topic, Duration relayInterval, int batchSize) {
}
