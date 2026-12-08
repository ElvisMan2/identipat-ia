import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, switchMap } from 'rxjs';
import { environment } from '../../environments/environment';
import { CsrfService } from './csrf.service';

export interface AnalysisCreatedResponse {
  analysisId: string;
  status: string;
  createdAt: string;
}

export interface PdfAnalysisLimits {
  maxFileSizeBytes: number;
  maxPages: number;
  standardMaxPerHour: number;
  standardMaxPer24Hours: number;
  standardAudioMaxPer24Hours: number;
  standardMaxActive: number;
  globalMaxActive: number;
  audioMaxPreprocessing: number;
}

export interface AnalysisResult {
  schemaVersion: string;
  summary: string;
  protectionOptions: Array<{
    type: string;
    applicability: string;
    protectedSubjectMatter: string;
    rationale: string;
    legalBasis: Array<{
      instrument: string;
      articles: string[];
    }>;
  }>;
  patentScreening: {
    applicable: boolean;
    article15: LegalScreeningAssessment;
    article20: LegalScreeningAssessment;
  };
  geneticResourceAccess: {
    assessment: string;
    rationale: string;
    missingInformation: string[];
  };
  traditionalKnowledgeAccess?: {
    assessment: string;
    rationale: string;
    missingInformation: string[];
  } | null;
  observations: string[];
  warnings: string[];
}

export interface LegalScreeningAssessment {
  assessment: string;
  rationale: string;
  matches: unknown[];
}

export interface AnalysisResponse {
  analysisId: string;
  inputType: string;
  status: string;
  createdAt: string;
  startedAt: string | null;
  completedAt: string | null;
  failedAt: string | null;
  result: AnalysisResult | null;
  failure: { code: string; message: string } | null;
}

export interface DiagnosticReport {
  reportVersion: string | null;
  analysisId: string | null;
  sourceResultVersion: string | null;
  inputType: string | null;
  analysisCompletedAt: string | null;
  title: string | null;
  summary: string | null;
  applicabilityNote: string | null;
  protectionOptions: DiagnosticProtectionOption[] | null;
  patentScreening: DiagnosticPatentScreening | null;
  geneticResourceAccess: DiagnosticGeneticResourceAccess | null;
  traditionalKnowledgeAccess?: DiagnosticTraditionalKnowledgeAccess | null;
  historicalPatentability: {
    outcome: string;
    rationale: string;
  } | null;
  observations: string[] | null;
  warnings: string[] | null;
  scope: string | null;
  disclaimer: {
    id: string | null;
    version: number | null;
    title: string | null;
    content: string | null;
  } | null;
}

export interface DiagnosticProtectionOption {
  type: string | null;
  name: string | null;
  relationshipQuestion: string | null;
  applicability: string | null;
  applicabilityLabel: string | null;
  protectedSubjectMatter: string | null;
  rationale: string | null;
  legalBasis: Array<{
    instrument: string | null;
    articles: string[] | null;
  }> | null;
  orientation: string | null;
}

export interface DiagnosticPatentScreening {
  title: string | null;
  context?: string | null;
  article15: DiagnosticScreeningArticle | null;
  article20: DiagnosticScreeningArticle | null;
  scopeNote?: string | null;
}

export interface DiagnosticScreeningArticle {
  article: string | null;
  assessment: string | null;
  assessmentLabel: string | null;
  rationale: string | null;
  matches: Array<{
    literal: string | null;
    rationale: string | null;
  }> | null;
}

export interface DiagnosticGeneticResourceAccess {
  assessment: string | null;
  assessmentLabel: string | null;
  rationale: string | null;
  missingInformation: string[] | null;
}

export interface DiagnosticTraditionalKnowledgeAccess {
  assessment: string | null;
  assessmentLabel: string | null;
  rationale: string | null;
  missingInformation: string[] | null;
}

export interface AnalysisGuidanceResponse {
  guidanceVersion: string;
  analysisId: string;
  resolvedAt: string;
  modalities: Array<{
    protectionType: string;
    name: string;
    applicability: string;
    applicabilityLabel: string;
    guideVersion: number;
    shortDescription: string;
    nextSteps: { contentHtml: string } | null;
    lastVerifiedAt: string;
  }>;
}

export interface GuidanceViewResponse {
  analysisId: string;
  protectionType: string;
  guideVersion: number;
  firstViewedAt: string;
}

@Injectable({
  providedIn: 'root'
})
export class StandardAnalysisService {
  private readonly http = inject(HttpClient);
  private readonly csrf = inject(CsrfService);
  private readonly endpoint = environment.apiBaseUrl;
  private readonly staticExamplesBaseUrl = environment.staticExamplesBaseUrl;

  getExampleDiagnosticReport(): Observable<DiagnosticReport> {
    return this.http.get<DiagnosticReport>(`${this.staticExamplesBaseUrl}/stati-report.json`);
  }

  getExampleGuidance(): Observable<AnalysisGuidanceResponse> {
    return this.http.get<AnalysisGuidanceResponse>(`${this.staticExamplesBaseUrl}/static-guidance.json`);
  }

  getPdfAnalysisLimits(): Observable<PdfAnalysisLimits> {
    return this.http.get<PdfAnalysisLimits>(`${this.endpoint}/analyses/pdf/limits`);
  }

  createTextAnalysis(
    description: string,
    idempotencyKey: string,
    accessToken = ''
  ): Observable<AnalysisCreatedResponse> {
    if (accessToken) {
      return this.http.post<AnalysisCreatedResponse>(
        `${this.endpoint}/analyses/text`,
        { description },
        { headers: { Authorization: `Bearer ${accessToken}`, 'Idempotency-Key': idempotencyKey } }
      );
    }

    return this.csrf.ensureToken().pipe(
      switchMap(() => this.http.post<AnalysisCreatedResponse>(
        `${this.endpoint}/analyses/text`,
        { description },
        {
          headers: this.csrf.headers().set('Idempotency-Key', idempotencyKey),
          withCredentials: true
        }
      ))
    );
  }

  createPdfAnalysis(
    file: File,
    idempotencyKey: string,
    accessToken = ''
  ): Observable<AnalysisCreatedResponse> {
    const body = new FormData();
    body.append('file', file, file.name);

    if (accessToken) {
      return this.http.post<AnalysisCreatedResponse>(
        `${this.endpoint}/analyses/pdf`,
        body,
        { headers: { Authorization: `Bearer ${accessToken}`, 'Idempotency-Key': idempotencyKey } }
      );
    }

    return this.csrf.ensureToken().pipe(
      switchMap(() => this.http.post<AnalysisCreatedResponse>(
        `${this.endpoint}/analyses/pdf`,
        body,
        {
          headers: this.csrf.headers().set('Idempotency-Key', idempotencyKey),
          withCredentials: true
        }
      ))
    );
  }

  createAudioAnalysis(
    file: File,
    idempotencyKey: string,
    accessToken = ''
  ): Observable<AnalysisCreatedResponse> {
    const body = new FormData();
    body.append('file', file, file.name);

    if (accessToken) {
      return this.http.post<AnalysisCreatedResponse>(
        `${this.endpoint}/analyses/audio`,
        body,
        { headers: { Authorization: `Bearer ${accessToken}`, 'Idempotency-Key': idempotencyKey } }
      );
    }

    return this.csrf.ensureToken().pipe(
      switchMap(() => this.http.post<AnalysisCreatedResponse>(
        `${this.endpoint}/analyses/audio`,
        body,
        {
          headers: this.csrf.headers().set('Idempotency-Key', idempotencyKey),
          withCredentials: true
        }

      ))
    );
  }

  createImageAnalysis(
    file: File,
    description: string,
    idempotencyKey: string,
    accessToken = ''
  ): Observable<AnalysisCreatedResponse> {
    const body = new FormData();
    body.append('file', file, file.name);
    if (description.trim()) body.append('description', description);
    if (accessToken) {
      return this.http.post<AnalysisCreatedResponse>(`${this.endpoint}/analyses/image`, body, {
        headers: { Authorization: `Bearer ${accessToken}`, 'Idempotency-Key': idempotencyKey }
      });
    }
    return this.csrf.ensureToken().pipe(
      switchMap(() => this.http.post<AnalysisCreatedResponse>(`${this.endpoint}/analyses/image`, body, {
        headers: this.csrf.headers().set('Idempotency-Key', idempotencyKey),
        withCredentials: true
      }))
    );
  }

  getAnalysis(analysisId: string, accessToken = ''): Observable<AnalysisResponse> {
    return this.http.get<AnalysisResponse>(
      `${this.endpoint}/analyses/${analysisId}`,
      accessToken
        ? { headers: { Authorization: `Bearer ${accessToken}` } }
        : { withCredentials: true }
    );
  }

  getReport(analysisId: string, accessToken = ''): Observable<DiagnosticReport> {
    return this.http.get<DiagnosticReport>(
      `${this.endpoint}/analyses/${encodeURIComponent(analysisId)}/report`,
      accessToken
        ? { headers: { Authorization: `Bearer ${accessToken}` } }
        : { withCredentials: true }
    );
  }

  getGuidance(analysisId: string, accessToken = ''): Observable<AnalysisGuidanceResponse> {
    return this.http.get<AnalysisGuidanceResponse>(
      `${this.endpoint}/analyses/${encodeURIComponent(analysisId)}/guidance`,
      accessToken
        ? { headers: { Authorization: `Bearer ${accessToken}` } }
        : { withCredentials: true }
    );
  }

  recordGuidanceView(analysisId: string, protectionType: string, guideVersion: number): Observable<GuidanceViewResponse> {
    return this.csrf.ensureToken().pipe(
      switchMap(() => this.http.post<GuidanceViewResponse>(
        `${this.endpoint}/analyses/${encodeURIComponent(analysisId)}/guidance/${encodeURIComponent(protectionType)}/view`,
        { guideVersion },
        { headers: this.csrf.headers(), withCredentials: true }
      ))
    );
  }

  getReportPdf(analysisId: string, accessToken = ''): Observable<Blob> {
    const url = `${this.endpoint}/analyses/${encodeURIComponent(analysisId)}/report.pdf`;
    return this.http.get(url, accessToken
      ? { headers: { Authorization: `Bearer ${accessToken}` }, responseType: 'blob' }
      : { withCredentials: true, responseType: 'blob' }
    );
  }

}
