package it.rolaconsulting.payment.demo;

import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Component;

/**
 * Faults injected on purpose, for the Migration Cockpit recording. Inert unless {@code demo.faults.enabled=true}:
 * only {@link DemoController}, which exists only then, can arm a fault.
 */
@Component
public class FaultSwitch {

    private final AtomicBoolean crashAfterTransfer = new AtomicBoolean();

    public void armCrashAfterTransfer() {
        crashAfterTransfer.set(true);
    }

    /** The transfer worker asks after the bank call: true once per arming, then false again. */
    public boolean crashAfterTransfer() {
        return crashAfterTransfer.getAndSet(false);
    }

    public static class InjectedFault extends RuntimeException {
        public InjectedFault(String message) {
            super(message);
        }
    }
}
