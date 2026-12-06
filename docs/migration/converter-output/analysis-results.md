# Conversion Report

## `payment.bpmn`
### Transfer rejected (`error-transfer-rejected`)

Type: error
Messages by severity:
### Claim payout (`payment`)

Type: process
Messages by severity:
* INFO (1)
  * Unused attribute &#39;historyTimeToLive&#39; on &#39;process&#39; is removed.
### Claim settled (`payout-requested`)

Type: startEvent
Messages by severity:
* TASK (1)
  * Execution Listener at &#39;end&#39; with implementation &#39;${execution.setVariable(&#39;paymentId&#39;, paymentIds.forClaim(execution.processBusinessKey))}&#39; can be transformed to a job worker. Please adjust the job type.
* INFO (1)
  * Added execution listener &#39;migrator&#39; to blank start event &#39;startEvent&#39; to be used by Camunda 7 Data Migrator.
### Validate bank account (`validate-account`)

Type: serviceTask
Messages by severity:
* REVIEW (1)
  * Delegate class or expression &#39;${validateBankAccount}&#39; has been transformed to job type &#39;validateBankAccount&#39;.
### Account valid? (`account-gateway`)

Type: exclusiveGateway
Messages by severity:
### Collect bank details (`collect-bank-details`)

Type: userTask
Messages by severity:
* TASK (1)
  * Element &#39;formData&#39; cannot be transformed. Migrate this Generated Task Form to a Camunda 8 form and link it manually. ([more information](https://docs.camunda.io/docs/components/modeler/forms/utilizing-forms/))
### Needs approval? (`approval-gateway`)

Type: exclusiveGateway
Messages by severity:
### Approve payout (`approve-payout`)

Type: userTask
Messages by severity:
* TASK (1)
  * Element &#39;formData&#39; cannot be transformed. Migrate this Generated Task Form to a Camunda 8 form and link it manually. ([more information](https://docs.camunda.io/docs/components/modeler/forms/utilizing-forms/))
### 48 h (`approval-overdue`)

Type: boundaryEvent
Messages by severity:
### Remind treasury (`send-approval-reminder`)

Type: serviceTask
Messages by severity:
* REVIEW (1)
  * Delegate class or expression &#39;${approvalReminder.send(execution)}&#39; has been transformed to job type &#39;approvalReminderSend&#39;.
### Reminder sent (`reminder-sent`)

Type: endEvent
Messages by severity:
### Approved? (`approved-gateway`)

Type: exclusiveGateway
Messages by severity:
### Report payout cancelled (`publish-payment-cancelled`)

Type: serviceTask
Messages by severity:
* REVIEW (1)
  * Delegate class or expression &#39;${paymentEvents.publish(execution, &#39;PaymentCancelled&#39;)}&#39; has been transformed to job type &#39;paymentEventsPublish&#39;.
### Payout cancelled (`payout-cancelled`)

Type: endEvent
Messages by severity:
### Book payout (`book-payout`)

Type: serviceTask
Messages by severity:
* REVIEW (1)
  * Delegate class or expression &#39;${bookPayout}&#39; has been transformed to job type &#39;bookPayout&#39;.
### `booking-compensation`

Type: boundaryEvent
Messages by severity:
### Reverse booking (`reverse-booking`)

Type: serviceTask
Messages by severity:
* REVIEW (1)
  * Delegate class or expression &#39;${reverseBooking}&#39; has been transformed to job type &#39;reverseBooking&#39;.
### Execute transfer (`execute-transfer`)

Type: serviceTask
Messages by severity:
* REVIEW (2)
  * Delegate class or expression &#39;${executeTransfer}&#39; has been transformed to job type &#39;executeTransfer&#39;.
  * Element &#39;failedJobRetryTimeCycle&#39; was transformed. The timecycle &#39;R3/PT10S&#39; was transformed to &#39;3&#39; retries. Please review. Please keep in mind that the timeout &#39;PT10S&#39;, &#39;PT10S&#39;, &#39;PT10S&#39; between the retries has to be defined by your worker implementation.
* INFO (1)
  * Unused attribute &#39;asyncBefore&#39; on &#39;serviceTask&#39; is removed.
### Transfer rejected (`transfer-rejected`)

Type: boundaryEvent
Messages by severity:
* WARNING (1)
  * Attribute &#39;errorMessageVariable&#39; with value &#39;transferRejection&#39; on &#39;errorEventDefinition&#39; is not supported.
### Undo booking (`compensate-booking`)

Type: intermediateThrowEvent
Messages by severity:
### Report payout completed (`publish-payment-completed`)

Type: serviceTask
Messages by severity:
* REVIEW (1)
  * Delegate class or expression &#39;${paymentEvents.publish(execution, &#39;PaymentCompleted&#39;)}&#39; has been transformed to job type &#39;paymentEventsPublish&#39;.
### Payout done (`payout-done`)

Type: endEvent
Messages by severity:
### `flow-start`

Type: sequenceFlow
Messages by severity:
### `flow-validated`

Type: sequenceFlow
Messages by severity:
### yes (`flow-account-valid`)

Type: sequenceFlow
Messages by severity:
* REVIEW (1)
  * Condition expression: Please review transformed expression: &#39;${accountValid}&#39; -&gt; &#39;&#x3D;accountValid&#39;. ([more information](https://docs.camunda.io/docs/components/modeler/bpmn/exclusive-gateways/#conditions))
### no (`flow-account-invalid`)

Type: sequenceFlow
Messages by severity:
### `flow-corrected`

Type: sequenceFlow
Messages by severity:
### above threshold, not yet approved (`flow-needs-approval`)

Type: sequenceFlow
Messages by severity:
* TASK (1)
  * Condition expression: Transformed expression: &#39;${paymentPolicy.needsApproval(amountMinor) and execution.getVariable(&#39;approved&#39;) &#x3D;&#x3D; null}&#39; -&gt; &#39;${paymentPolicy.needsApproval(amountMinor) and execution.getVariable(&#39;approved&#39;) &#x3D;&#x3D; null}&#39;. Method invocation is not possible in FEEL. ([more information](https://docs.camunda.io/docs/components/modeler/bpmn/exclusive-gateways/#conditions))
### `flow-no-approval`

Type: sequenceFlow
Messages by severity:
### `flow-overdue`

Type: sequenceFlow
Messages by severity:
### `flow-reminded`

Type: sequenceFlow
Messages by severity:
### `flow-to-approved-gateway`

Type: sequenceFlow
Messages by severity:
### yes (`flow-approved`)

Type: sequenceFlow
Messages by severity:
* REVIEW (1)
  * Condition expression: Please review transformed expression: &#39;${approved}&#39; -&gt; &#39;&#x3D;approved&#39;. ([more information](https://docs.camunda.io/docs/components/modeler/bpmn/exclusive-gateways/#conditions))
### no (`flow-rejected`)

Type: sequenceFlow
Messages by severity:
### `flow-cancelled`

Type: sequenceFlow
Messages by severity:
### `flow-booked`

Type: sequenceFlow
Messages by severity:
### `flow-transferred`

Type: sequenceFlow
Messages by severity:
### `flow-published`

Type: sequenceFlow
Messages by severity:
### `flow-to-compensation`

Type: sequenceFlow
Messages by severity:
### `flow-compensated`

Type: sequenceFlow
Messages by severity:
