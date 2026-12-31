package ua.obs.compliance.application;

import java.time.Clock;
import java.time.Duration;
import java.util.EnumMap;
import java.util.HashSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import ua.obs.compliance.domain.ComplianceProblem;
import ua.obs.compliance.domain.ListCode;
import ua.obs.compliance.domain.ListInfo;

/** Only complete authenticated deliveries can advance freshness. A refusal keeps the last snapshot for review. */
@Service
public class ListImport {
    private static final Logger LOG = LoggerFactory.getLogger(ListImport.class);
    private final ListFiles files;
    private final ListStore store;
    private final TransactionOperations tx;
    private final Clock clock;
    private final ComplianceProperties.Lists settings;

    public ListImport(ListFiles files, ListStore store, TransactionOperations tx, Clock clock, ComplianceProperties properties) {
        this.files = files; this.store = store; this.tx = tx; this.clock = clock; this.settings = properties.lists();
    }

    public void run() {
        var loaded = new EnumMap<ListCode, ListInfo>(ListCode.class);
        tx.execute(status -> store.lists()).forEach(list -> loaded.put(list.code(), list));
        for (var code : ListCode.values()) {
            var previous = loaded.getOrDefault(code, ListInfo.empty(code));
            try { load(previous); }
            catch (ComplianceProblem problem) { failed(previous, problem.code()); }
            catch (RuntimeException failure) {
                LOG.error("Sanctions list {} was not loaded: {}", code, failure.getClass().getName());
                failed(previous, "LOAD_FAILED");
            }
        }
    }

    private void load(ListInfo previous) {
        var code = previous.code();
        var delivery = files.latest(code).orElse(null);
        if (delivery == null) {
            if (settings.required().contains(code) || previous.version() > 0) throw ComplianceProblem.rejected("MISSING_FILES");
            return;
        }
        validate(previous, delivery);
        if (previous.sourceVersion() == delivery.sourceVersion()) return;

        // Parse outside the transaction. The files adapter verifies the exact bytes consumed by each parser.
        var subjects = delivery.read();
        if (subjects.isEmpty()) throw ComplianceProblem.rejected("EMPTY_LIST");
        var ids = new HashSet<String>();
        for (var subject : subjects) if (!ids.add(subject.sourceId())) throw ComplianceProblem.rejected("DUPLICATE_SUBJECT");
        tx.executeWithoutResult(status -> {
            var current = store.lock(code);
            // A different instance may have installed a newer revision while this one parsed.
            validate(current, delivery);
            boolean same = current.sourceVersion() > 0 && delivery.hash().equals(current.contentHash()) && subjects.size() == current.subjects();
            var next = new ListInfo(code, same ? current.version() : current.version() + 1, subjects.size(), delivery.hash(),
                    delivery.obtainedAt(), null, delivery.sourceVersion(), settings.publicKey());
            if (same) store.update(next);
            else {
                if (code != ListCode.BANK && subjects.size() * 2L < current.subjects()) throw ComplianceProblem.rejected("SUSPICIOUS_SHRINK");
                store.replace(next, subjects, clock.instant());
            }
        });
        LOG.info("Sanctions list {} verified: {} subjects, delivery {}", code, subjects.size(), delivery.sourceVersion());
    }

    private void validate(ListInfo current, ListFiles.Delivery delivery) {
        var age = Duration.between(delivery.obtainedAt(), clock.instant());
        if (age.isNegative()) throw ComplianceProblem.rejected("FUTURE_LIST");
        if (age.compareTo(settings.maxAge()) >= 0) throw ComplianceProblem.rejected("STALE_LIST");
        if (current.sourceVersion() == 0) return; // A legacy filesystem timestamp conveys no trusted ordering.
        if (delivery.sourceVersion() < current.sourceVersion()
                || current.obtainedAt() != null && delivery.obtainedAt().isBefore(current.obtainedAt()))
            throw ComplianceProblem.rejected("LIST_ROLLBACK");
        if (delivery.sourceVersion() == current.sourceVersion()
                && (!delivery.hash().equals(current.contentHash()) || !delivery.obtainedAt().equals(current.obtainedAt())
                || !settings.publicKey().equals(current.signingKey())))
            throw ComplianceProblem.rejected("VERSION_CONFLICT");
        // A bad or partial update might contain new sanctions. Restoring the prior files is not a new check.
        if (current.lastError() != null && delivery.sourceVersion() == current.sourceVersion())
            throw ComplianceProblem.rejected("NEW_DELIVERY_REQUIRED");
    }

    private void failed(ListInfo previous, String error) {
        if (error.equals(previous.lastError())) return;
        LOG.warn("Sanctions list {} refused: {}", previous.code(), error);
        tx.executeWithoutResult(status -> {
            var current = store.lock(previous.code());
            // A failed attempt must not invalidate a newer successful import by another instance.
            if (current.equals(previous)) store.update(current.refused(error));
        });
    }
}
