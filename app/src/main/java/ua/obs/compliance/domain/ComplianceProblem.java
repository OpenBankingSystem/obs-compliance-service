package ua.obs.compliance.domain;

/** Stable failure code without request content. */
public final class ComplianceProblem extends RuntimeException {
    public enum Kind { INVALID, NOT_FOUND, CONFLICT, REJECTED }
    private final Kind kind;
    public ComplianceProblem(Kind kind, String code) { super(code); this.kind = kind; }
    public Kind kind() { return kind; }
    public String code() { return getMessage(); }
    public static ComplianceProblem invalid(String code) { return new ComplianceProblem(Kind.INVALID, code); }
    public static ComplianceProblem rejected(String code) { return new ComplianceProblem(Kind.REJECTED, code); }
}
