package ua.obs.compliance.interfaces.grpc;

import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Exact SPIFFE URI SAN allowlists. An empty list denies the service. */
@ConfigurationProperties("compliance.grpc")
public record WorkloadAccessProperties(Set<String> screeningCallers, Set<String> reviewers) {
    public WorkloadAccessProperties {
        screeningCallers = screeningCallers == null ? Set.of() : Set.copyOf(screeningCallers);
        reviewers = reviewers == null ? Set.of() : Set.copyOf(reviewers);
    }
}
