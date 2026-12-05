package it.rolaconsulting.payment.identity;

import org.camunda.bpm.engine.IdentityService;
import org.camunda.bpm.engine.identity.Group;
import org.camunda.bpm.engine.identity.User;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Fictional treasury officer for the demo: marta / marta, group treasury. (demo / demo is the admin.) */
@Component
class DemoUsers {

    private final IdentityService identity;

    DemoUsers(IdentityService identity) {
        this.identity = identity;
    }

    @EventListener
    void create(ApplicationReadyEvent event) {
        if (identity.createGroupQuery().groupId("treasury").count() == 0) {
            Group treasury = identity.newGroup("treasury");
            treasury.setName("Treasury");
            treasury.setType("WORKFLOW");
            identity.saveGroup(treasury);
        }
        if (identity.createUserQuery().userId("marta").count() == 0) {
            User marta = identity.newUser("marta");
            marta.setFirstName("Marta");
            marta.setLastName("Lewandowska (treasury)");
            marta.setPassword("marta");
            marta.setEmail("marta@example.com");
            identity.saveUser(marta);
            identity.createMembership("marta", "treasury");
        }
        if (identity.createUserQuery().userId("demo").memberOfGroup("treasury").count() == 0) {
            identity.createMembership("demo", "treasury");
        }
    }
}
