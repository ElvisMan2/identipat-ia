package com.mnk.identipatia.analysis.repository;

import com.mnk.identipatia.analysis.model.AnalysisImageDocument;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AnalysisImageDocumentRepository extends JpaRepository<AnalysisImageDocument, UUID> {
}
