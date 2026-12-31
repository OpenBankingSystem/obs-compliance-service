package ua.obs.compliance.application;

import java.time.Duration;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import ua.obs.compliance.domain.ListCode;

/** Decisions that belong to the bank's compliance policy. */
@ConfigurationProperties("compliance")
public record ComplianceProperties(@DefaultValue Lists lists, @DefaultValue Matching matching) {
    public record Lists(String directory, String publicKey, @DefaultValue({"UA_NSDC", "UN"}) Set<ListCode> required, @DefaultValue("P7D") Duration maxAge) {
        public Lists {
            required = Set.copyOf(required);
            if (required.isEmpty()) throw new IllegalArgumentException("compliance.lists.required must not be empty");
            if (maxAge.isNegative() || maxAge.isZero()) throw new IllegalArgumentException("compliance.lists.max-age must be positive");
        }
        public boolean fresh(ua.obs.compliance.domain.ListInfo list, java.time.Instant now) {
            return directory != null && !directory.isBlank() && list.fresh(now, maxAge, publicKey);
        }
    }
    public record Matching(@DefaultValue("0.88") double reviewScore, @DefaultValue({"RU", "BY"}) Set<String> prohibitedCountries) {
        public Matching {
            prohibitedCountries = Set.copyOf(prohibitedCountries);
            if (reviewScore < 0.7 || reviewScore > 1 || !prohibitedCountries.stream().allMatch(code -> code.matches("[A-Z]{2}")))
                throw new IllegalArgumentException("Invalid compliance.matching settings");
        }
    }
}
