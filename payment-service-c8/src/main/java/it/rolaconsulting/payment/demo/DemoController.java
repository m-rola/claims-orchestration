package it.rolaconsulting.payment.demo;

import it.rolaconsulting.payment.bank.FakeBank;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Demo only, off by default ({@code demo.faults.enabled}): arms a fault and shows what the fake bank was asked. */
@RestController
@RequestMapping("/demo")
@ConditionalOnProperty(name = "demo.faults.enabled", havingValue = "true")
class DemoController {

    private final FaultSwitch faults;
    private final FakeBank bank;

    DemoController(FaultSwitch faults, FakeBank bank) {
        this.faults = faults;
        this.bank = bank;
    }

    /** The next transfer job fails once after the bank accepted the transfer, before it completes. */
    @PostMapping("/faults/crash-after-transfer")
    void crashAfterTransfer() {
        faults.armCrashAfterTransfer();
    }

    @GetMapping("/bank/requests")
    List<FakeBank.Request> bankRequests() {
        return bank.requests();
    }
}
