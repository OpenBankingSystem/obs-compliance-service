package ua.obs.compliance.domain;

/** CLEAR lets the operation go on, REVIEW waits for an officer, BLOCKED is final for this operation. */
public enum ScreeningStatus { CLEAR, REVIEW, BLOCKED }
