package it.rolaconsulting.payment.process;

import io.camunda.client.annotation.JobWorker;
import org.springframework.stereotype.Component;

/**
 * The start event's execution listener is {@code =if legacyId != null then "migrator" else "noop"}: jobs for
 * instances moved by the Camunda 7 Data Migrator are taken by the migrator; this completes the rest, so payouts
 * started here do not wait at the start event while the listener is still in the model.
 */
@Component
public class MigrationListeners {

    @JobWorker(type = "noop")
    public void noop() {
    }
}
