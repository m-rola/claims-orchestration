package it.rolaconsulting.fraud;

import io.camunda.client.annotation.Deployment;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The fraud check, a separate service with its own process. It knows the claims system only through the
 * {@code claims.events} topic and one message name back — no shared database, no call activity.
 */
@SpringBootApplication
@Deployment(resources = {"classpath*:/bpmn/**/*.bpmn", "classpath*:/dmn/**/*.dmn", "classpath*:/forms/**/*.form"})
public class FraudServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(FraudServiceApplication.class, args);
    }
}
