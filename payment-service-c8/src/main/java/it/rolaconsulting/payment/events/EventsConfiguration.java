package it.rolaconsulting.payment.events;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
class EventsConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** A ClaimSettled that cannot be handled (Camunda or the database down) is retried, never skipped. */
    @Bean
    DefaultErrorHandler kafkaErrorHandler() {
        return new DefaultErrorHandler(new FixedBackOff(5000, FixedBackOff.UNLIMITED_ATTEMPTS));
    }
}
