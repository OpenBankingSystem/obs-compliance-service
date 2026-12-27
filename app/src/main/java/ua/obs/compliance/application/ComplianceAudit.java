package ua.obs.compliance.application;

import java.util.UUID;
import ua.obs.compliance.domain.ReviewCase;

/** Port to the central audit; joins the caller's transaction. */
public interface ComplianceAudit {
    void caseOpened(String workload, ReviewCase opened);
    void caseDecided(UUID employee, ReviewCase decided);
}
