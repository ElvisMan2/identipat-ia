package com.mnk.identipatia.guidance.service;

import com.mnk.identipatia.analysis.result.v2.ProtectionType;
import com.mnk.identipatia.audit.AuditContext;
import com.mnk.identipatia.audit.AuditContextException;
import com.mnk.identipatia.audit.AuditOrigin;
import com.mnk.identipatia.audit.JpaAuditAdapter;
import com.mnk.identipatia.guidance.model.ProtectionGuideVersionCounter;
import com.mnk.identipatia.guidance.repository.ProtectionGuideVersionCounterRepository;
import org.springframework.stereotype.Service;

@Service
public class ProtectionGuideVersionService {
    private final ProtectionGuideVersionCounterRepository repository;
    private final JpaAuditAdapter auditAdapter;

    public ProtectionGuideVersionService(ProtectionGuideVersionCounterRepository repository,
            JpaAuditAdapter auditAdapter) {
        this.repository = repository;
        this.auditAdapter = auditAdapter;
    }

    public long nextVersion(ProtectionType protectionType, AuditContext auditContext) {
        if (auditContext == null || auditContext.origin() != AuditOrigin.ADMIN) {
            throw new AuditContextException("Guide version actor must be a verified ADMIN");
        }
        ProtectionGuideVersionCounter counter = repository.findByProtectionTypeForUpdate(protectionType)
                .orElseThrow(() -> new IllegalStateException("Missing protection guide version counter"));
        long version = counter.getNextVersion();
        auditAdapter.update(counter, auditContext);
        counter.setNextVersion(version + 1);
        return version;
    }

    public void lock(ProtectionType protectionType) {
        repository.findByProtectionTypeForUpdate(protectionType)
                .orElseThrow(() -> new IllegalStateException("Missing protection guide version counter"));
    }
}
