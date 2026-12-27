package ua.obs.compliance.application;

import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import ua.obs.compliance.domain.ComplianceProblem;
import ua.obs.compliance.domain.ListCode;
import ua.obs.compliance.domain.ListInfo;

/** Loads delivered lists. A list is replaced as a whole or not at all, and a refused file never removes the previous one. */
@Service
public class ListImport {
    private static final Logger LOG = LoggerFactory.getLogger(ListImport.class);
    private final ListFiles files;
    private final ListStore store;
    private final TransactionOperations tx;
    private final Clock clock;
    /** Damaged files are not parsed again until they change. */
    private final Map<ListCode, String> refused = new ConcurrentHashMap<>();

    public ListImport(ListFiles files, ListStore store, TransactionOperations tx, Clock clock) { this.files = files; this.store = store; this.tx = tx; this.clock = clock; }

    public void run() {
        for (var code : ListCode.values()) {
            try { load(code); }
            catch (ComplianceProblem problem) { failed(code, problem.code()); }
            catch (RuntimeException failure) {
                LOG.error("Sanctions list {} was not loaded: {}", code, failure.getClass().getName());
                failed(code, "LOAD_FAILED");
            }
        }
    }

    private void load(ListCode code) {
        var delivery = files.latest(code).orElse(null);
        if (delivery == null || delivery.hash().equals(refused.get(code))) return;
        var known = tx.execute(status -> store.lists()).stream().filter(list -> list.code() == code).findFirst().orElse(null);
        if (known != null && delivery.hash().equals(known.contentHash())) {
            if (known.lastError() != null || !delivery.obtainedAt().equals(known.obtainedAt())) tx.executeWithoutResult(status -> {
                var current = store.lock(code);
                if (delivery.hash().equals(current.contentHash())) store.update(new ListInfo(code, current.version(), current.subjects(), current.contentHash(), delivery.obtainedAt(), null));
            });
            return;
        }
        try { replace(code, delivery); }
        catch (ComplianceProblem problem) {
            refused.put(code, delivery.hash());
            throw problem;
        }
    }

    private void replace(ListCode code, ListFiles.Delivery delivery) {
        var subjects = delivery.read();
        if (subjects.isEmpty()) throw ComplianceProblem.rejected("EMPTY_LIST");
        tx.executeWithoutResult(status -> {
            var current = store.lock(code);
            if (delivery.hash().equals(current.contentHash())) return;
            // Losing half of a sanctions list at once is a broken delivery, not a political event.
            if (code != ListCode.BANK && subjects.size() * 2 < current.subjects()) throw ComplianceProblem.rejected("SUSPICIOUS_SHRINK");
            store.replace(new ListInfo(code, current.version() + 1, subjects.size(), delivery.hash(), delivery.obtainedAt(), null), subjects, clock.instant());
        });
        refused.remove(code);
        LOG.info("Sanctions list {} loaded: {} subjects", code, subjects.size());
    }

    private void failed(ListCode code, String error) {
        LOG.warn("Sanctions list {} refused: {}", code, error);
        tx.executeWithoutResult(status -> {
            var current = store.lock(code);
            store.update(new ListInfo(code, current.version(), current.subjects(), current.contentHash(), current.obtainedAt(), error));
        });
    }
}
