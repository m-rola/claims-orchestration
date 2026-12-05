package it.rolaconsulting.payment;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Payouts on Camunda 7.24 — embedded engine, Cockpit and Tasklist on port 8092. Written the way many Camunda 7
 * applications are: Java delegates and bean expressions, JUEL conditions, generated forms, one database
 * transaction around the engine and the application's own tables. It talks to the Camunda 8 claims system only
 * through Kafka.
 */
@SpringBootApplication
@EnableScheduling
public class PaymentServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(PaymentServiceApplication.class, args);
    }
}
