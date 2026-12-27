package ua.obs.compliance.infrastructure.audit;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Timestamp;
import com.google.protobuf.util.JsonFormat;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.stereotype.Component;
import ua.obs.audit.api.v1.*;
import ua.obs.compliance.application.ComplianceAudit;
import ua.obs.compliance.domain.ReviewCase;
import ua.obs.messaging.AuditOutboxStore;

/** Names of parties and listed subjects stay out of the audit. */
@Component
class OutboxComplianceAudit implements ComplianceAudit {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final AuditOutboxStore outbox;
    private final Clock clock;
    OutboxComplianceAudit(AuditOutboxStore outbox, Clock clock) { this.outbox = outbox; this.clock = clock; }

    @Override public void caseOpened(String workload, ReviewCase opened) {
        append("COMPLIANCE_CASE_OPENED", AuditOperation.AUDIT_OPERATION_CREATE, AuditActorType.AUDIT_ACTOR_TYPE_WORKLOAD, workload, AuditChannel.AUDIT_CHANNEL_API, opened);
    }
    @Override public void caseDecided(UUID employee, ReviewCase decided) {
        append("COMPLIANCE_CASE_" + decided.state(), AuditOperation.AUDIT_OPERATION_UPDATE, AuditActorType.AUDIT_ACTOR_TYPE_EMPLOYEE, employee.toString(), AuditChannel.AUDIT_CHANNEL_BACKOFFICE, decided);
    }
    private void append(String action, AuditOperation operation, AuditActorType type, String actor, AuditChannel channel, ReviewCase value) {
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var id = new UUID((now.toEpochMilli() << 16) | 0x7000L | RANDOM.nextInt(4096), (RANDOM.nextLong() & 0x3fffffffffffffffL) | 0x8000000000000000L);
        var event = AuditEvent.newBuilder().setSchemaVersion(1).setEventId(id.toString()).setOccurredAt(Timestamp.newBuilder().setSeconds(now.getEpochSecond()).setNanos(now.getNano()))
                .setSource("obs-compliance-service").setAction(action).setOperation(operation).setOutcome(AuditOutcome.AUDIT_OUTCOME_SUCCESS)
                .setActor(AuditActor.newBuilder().setType(type).setId(actor)).setAccess(AuditAccess.newBuilder().setChannel(channel)).setClientId(value.subject().clientId().toString())
                .setResource(AuditResource.newBuilder().setType("COMPLIANCE_CASE").setId(value.id().toString()).setRevision(value.revision()))
                .putAttributes("compliance.subject", value.subject().type() + ":" + value.subject().id()).build();
        try { outbox.append(id, event.getClientId(), JsonFormat.printer().omittingInsignificantWhitespace().print(event)); }
        catch (InvalidProtocolBufferException failure) { throw new IllegalStateException("AUDIT_SERIALIZATION_FAILED", failure); }
    }
}
