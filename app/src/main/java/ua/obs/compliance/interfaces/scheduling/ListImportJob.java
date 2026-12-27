package ua.obs.compliance.interfaces.scheduling;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ua.obs.compliance.application.ListImport;

@Component
@ConditionalOnProperty(name = "compliance.lists.import-enabled", havingValue = "true", matchIfMissing = true)
class ListImportJob {
    private final ListImport lists;
    ListImportJob(ListImport lists) { this.lists = lists; }
    @Scheduled(fixedDelayString = "${compliance.lists.check-interval:PT5M}") void run() { lists.run(); }
}
