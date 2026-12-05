package it.rolaconsulting.payment.identity;

import static org.assertj.core.api.Assertions.assertThat;

import it.rolaconsulting.payment.PaymentTestSupport;
import org.camunda.bpm.engine.IdentityService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class DemoUsersTest extends PaymentTestSupport {

    @Autowired
    IdentityService identity;

    @Test
    void treasuryCanLogIntoTasklist() {
        assertThat(identity.checkPassword("marta", "marta")).isTrue();
        assertThat(identity.createUserQuery().memberOfGroup("treasury").list())
                .extracting("id").containsExactlyInAnyOrder("marta", "demo");
    }
}
