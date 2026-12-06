package it.rolaconsulting.payment;

import io.camunda.client.annotation.Deployment;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * The payout after the migration to Camunda 8 (M10): job workers instead of delegates and bean expressions,
 * Camunda Forms instead of generated forms, the same database, Kafka topics and consumer group as the
 * Camunda 7 service it replaces.
 */
@SpringBootApplication
@EnableScheduling
@Deployment(resources = {"classpath*:/bpmn/*.bpmn", "classpath*:/forms/*.form"})
public class PaymentServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(PaymentServiceApplication.class, args);
    }
}
