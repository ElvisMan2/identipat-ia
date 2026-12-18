package com.mnk.identipatia.audit;

/** Proposed stable catalog; deployment and seed identities require review before activation. */
public enum TechnicalActor {
    ANALYSIS_WORKER,
    ADMISSION_MAINTENANCE,
    IDEMPOTENCY_MAINTENANCE,
    PDF_RETENTION,
    IMAGE_RETENTION,
    SESSION_EXPIRATION,
    SESSION_USER_INACTIVE,
    MIGRATION,
    REPORT_BOOTSTRAP,
    GUIDE_BOOTSTRAP,
    LEGAL_BOOTSTRAP,
    ADMIN_PROVISIONING
}
