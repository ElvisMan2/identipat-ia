import { CommonModule } from '@angular/common';
import { DOCUMENT } from '@angular/common';
import { Component, computed, inject, Signal, signal, WritableSignal } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { AbstractControl, FormBuilder, ReactiveFormsModule, ValidationErrors, Validators } from '@angular/forms';
import { NavigationEnd, Router } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Alignment, Bold, ClassicEditor, EditorConfig, Essentials, FindAndReplace, Heading, Image, ImageInsert, Italic, Link, List, Paragraph, RemoveFormat, SourceEditing, Strikethrough, Underline } from 'ckeditor5';
import { filter, forkJoin, Observable } from 'rxjs';
import { StandardUserRegistrationRequest, UserService } from './services/user.service';
import { User } from './models/user.model';
import { AdminAnalysis, AdminAnalysisService, AnalysisStatus } from './services/admin-analysis.service';
import { AdminReportDisclaimerService, ReportDisclaimer } from './services/admin-report-disclaimer.service';
import { AdminProtectionGuideService, ProtectionGuide } from './services/admin-protection-guide.service';
import { AnalysisGuidanceResponse, AnalysisResponse, DiagnosticReport, PdfAnalysisLimits, StandardAnalysisService } from './services/standard-analysis.service';
import { CsrfService } from './services/csrf.service';
import { LegalDocument, LegalDocumentService } from './services/legal-document.service';
import { StandardSessionResponse, StandardSessionService } from './services/standard-session.service';
import { TrustFooter } from './components/trust-footer/trust-footer';
import { LegalPageComponent } from './components/legal-page/legal-page';
import { AnalysisResultPageComponent, OpenNextStepsRequest } from './components/analysis-result-page/analysis-result-page';
import { PublicAccessPageComponent } from './components/public-access-page/public-access-page';
import { StandardAnalysisPageComponent } from './components/standard-analysis-page/standard-analysis-page';
import { AdminPanelShellComponent } from './components/admin-panel-shell/admin-panel-shell';
import { AdminPredictionsAction, AdminPredictionsSectionComponent } from './components/admin-predictions-section/admin-predictions-section';
import { AdminProfileSectionComponent } from './components/admin-profile-section/admin-profile-section';
import { AdminSettingsSectionComponent, AdminSettingsViewModel, OrientationViewState, SettingsAction } from './components/admin-settings-section/admin-settings-section';
import { AdminUsersAction, AdminUsersSectionComponent } from './components/admin-users-section/admin-users-section';

const adminSettingsReloadKey = 'identipat.admin.reloadSection';
const standardPredictionCountKey = 'identipat.standard.predictionCount';
const standardLastCountedAnalysisKey = 'identipat.standard.lastCountedAnalysis';
const standardPredictionLimit = 3;
type AdditionalOrientationType = 'INDUSTRIAL_DESIGN' | 'COPYRIGHT' | 'DISTINCTIVE_SIGN' | 'PLANT_BREEDER_CERTIFICATE' | 'TRADE_SECRET';
type StandardAccessState = 'UNIDENTIFIED' | 'IDENTIFYING' | 'SESSION_CREATING' | 'CONSENT_REQUIRED' | 'READY' | 'BLOCKED';
type AnalysisIntentType = 'TEXT' | 'PDF' | 'AUDIO' | 'IMAGE';
const AUDIO_RECORDING_LIMIT_MS = 60_000;

interface PendingAnalysisIntent {
  type: AnalysisIntentType;
  key: string;
  description: string | null;
  file: File | null;
  analysisId: string | null;
}

interface OrientationEditorState {
  shortDescription: WritableSignal<string>;
  savedShortDescription: WritableSignal<string>;
  shortDescriptionInvalid: Signal<boolean>;
  html: WritableSignal<string>;
  savedHtml: WritableSignal<string>;
  hasChanges: Signal<boolean>;
  canSave: Signal<boolean>;
  saving: WritableSignal<boolean>;
  message: WritableSignal<string>;
  error: WritableSignal<string>;
  latestGuide: WritableSignal<ProtectionGuide | null>;
  savedDraft: WritableSignal<ProtectionGuide | null>;
  activating: WritableSignal<boolean>;
  showPublishModal: WritableSignal<boolean>;
  editorInstance: { setData(data: string): void } | null;
}

@Component({
  selector: 'app-root',
  imports: [CommonModule, ReactiveFormsModule, TrustFooter, LegalPageComponent, AnalysisResultPageComponent, PublicAccessPageComponent, StandardAnalysisPageComponent, AdminPanelShellComponent, AdminPredictionsSectionComponent, AdminProfileSectionComponent, AdminSettingsSectionComponent, AdminUsersSectionComponent],
  templateUrl: './app.html',
  styleUrl: './app.css'
})
export class App {
  private readonly fb = inject(FormBuilder);
  private readonly document = inject(DOCUMENT);
  private readonly router = inject(Router);
  private readonly userService = inject(UserService);
  private readonly adminAnalysisService = inject(AdminAnalysisService);
  private readonly adminReportDisclaimerService = inject(AdminReportDisclaimerService);
  private readonly adminProtectionGuideService = inject(AdminProtectionGuideService);
  private readonly standardAnalysisService = inject(StandardAnalysisService);
  private readonly standardSessionService = inject(StandardSessionService);
  private readonly legalDocumentService = inject(LegalDocumentService);
  private readonly csrfService = inject(CsrfService);
  private readonly defaultAdminPassword = 'admin';
  private readonly useExampleAnalysis = false;

  readonly users = signal<User[]>([]);
  readonly userPage = signal(0);
  readonly userPageSize = signal(10);
  readonly userSearch = signal('');
  readonly userStatus = signal('');
  readonly userType = signal('');
  readonly userTotalPages = signal(0);
  readonly userTotalElements = signal(0);
  readonly downloadingUsers = signal(false);
  readonly analyses = signal<AdminAnalysis[]>([]);
  readonly analysisPage = signal(0);
  readonly analysisPageSize = signal(10);
  readonly analysisSearch = signal('');
  readonly analysisFrom = signal('');
  readonly analysisTo = signal('');
  readonly downloadingAnalyses = signal(false);
  readonly analysisTotalPages = signal(0);
  readonly analysisTotalElements = signal(0);
  readonly latestReportDisclaimer = signal<ReportDisclaimer | null>(null);
  readonly disclaimerTitle = signal('');
  readonly savedDisclaimerTitle = signal('');
  readonly disclaimerContent = signal('');
  readonly savedDisclaimerContent = signal('');
  readonly hasUnsavedDisclaimerChanges = computed(() =>
    this.latestReportDisclaimer() !== null
    && (this.disclaimerTitle() !== this.savedDisclaimerTitle()
      || this.disclaimerContent() !== this.savedDisclaimerContent())
  );
  readonly settingsLoading = signal(false);
  readonly settingsError = signal('');
  readonly settingsLoaded = signal(false);
  readonly savingDisclaimerDraft = signal(false);
  readonly disclaimerDraftMessage = signal('');
  readonly disclaimerDraftError = signal('');
  readonly savedDisclaimerDraft = signal<ReportDisclaimer | null>(null);
  readonly activatingDisclaimer = signal(false);
  readonly disclaimerActivationMessage = signal('');
  readonly disclaimerActivationError = signal('');
  readonly showPublishDisclaimerModal = signal(false);
  readonly legalDocument = signal<LegalDocument | null>(null);
  readonly legalLoading = signal(false);
  readonly legalError = signal('');
  readonly consentChecked = signal(false);
  readonly consentSaving = signal(false);
  readonly consentMessage = signal('');
  readonly standardAccessState = signal<StandardAccessState>('UNIDENTIFIED');
  readonly legalAdminDocument = signal<LegalDocument | null>(null);
  readonly legalAdminTitle = signal('');
  readonly legalAdminHtml = signal('');
  readonly legalAdminLoading = signal(false);
  readonly legalAdminSaving = signal(false);
  readonly legalAdminMessage = signal('');
  readonly legalAdminError = signal('');
  readonly legalAdminHasChanges = computed(() => {
    const current = this.legalAdminDocument();
    return this.legalAdminTitle().trim() !== (current?.title ?? '')
      || this.legalAdminHtml() !== (current?.contentHtml ?? '');
  });
  readonly patentOrientationShortDescription = signal('');
  readonly savedPatentOrientationShortDescription = signal('');
  readonly patentOrientationShortDescriptionInvalid = computed(() => {
    const length = this.patentOrientationShortDescription().trim().length;
    return length > 0 && (length < 30 || length > 240);
  });
  readonly patentOrientationHtml = signal('');
  readonly savedPatentOrientationHtml = signal('');
  readonly hasPatentOrientationChanges = computed(() =>
    this.patentOrientationShortDescription() !== this.savedPatentOrientationShortDescription()
    || this.patentOrientationHtml() !== this.savedPatentOrientationHtml()
  );
  readonly patentOrientationCanSave = computed(() => {
    const descriptionLength = this.patentOrientationShortDescription().trim().length;
    return descriptionLength >= 20 && descriptionLength <= 240 && this.patentOrientationHtml().trim().length > 0;
  });
  readonly savingPatentOrientation = signal(false);
  readonly patentOrientationMessage = signal('');
  readonly patentOrientationError = signal('');
  readonly latestPatentGuide = signal<ProtectionGuide | null>(null);
  readonly savedPatentOrientationDraft = signal<ProtectionGuide | null>(null);
  readonly activatingPatentOrientation = signal(false);
  readonly showPublishPatentOrientationModal = signal(false);
  readonly utilityModelOrientationShortDescription = signal('');
  readonly savedUtilityModelOrientationShortDescription = signal('');
  readonly utilityModelOrientationShortDescriptionInvalid = computed(() => {
    const length = this.utilityModelOrientationShortDescription().trim().length;
    return length > 0 && (length < 30 || length > 240);
  });
  readonly utilityModelOrientationHtml = signal('');
  readonly savedUtilityModelOrientationHtml = signal('');
  readonly hasUtilityModelOrientationChanges = computed(() =>
    this.utilityModelOrientationShortDescription() !== this.savedUtilityModelOrientationShortDescription()
    || this.utilityModelOrientationHtml() !== this.savedUtilityModelOrientationHtml()
  );
  readonly utilityModelOrientationCanSave = computed(() => {
    const descriptionLength = this.utilityModelOrientationShortDescription().trim().length;
    return descriptionLength >= 20 && descriptionLength <= 240 && this.utilityModelOrientationHtml().trim().length > 0;
  });
  readonly savingUtilityModelOrientation = signal(false);
  readonly utilityModelOrientationMessage = signal('');
  readonly utilityModelOrientationError = signal('');
  readonly latestUtilityModelGuide = signal<ProtectionGuide | null>(null);
  readonly savedUtilityModelOrientationDraft = signal<ProtectionGuide | null>(null);
  readonly activatingUtilityModelOrientation = signal(false);
  readonly showPublishUtilityModelOrientationModal = signal(false);
  readonly additionalOrientationSections: ReadonlyArray<{ type: AdditionalOrientationType; label: string }> = [
    { type: 'INDUSTRIAL_DESIGN', label: 'Diseño industrial' },
    { type: 'COPYRIGHT', label: 'Derecho de autor' },
    { type: 'DISTINCTIVE_SIGN', label: 'Signo distintivo' },
    { type: 'PLANT_BREEDER_CERTIFICATE', label: 'Certificado de obtentor' },
    { type: 'TRADE_SECRET', label: 'Secreto empresarial' }
  ];
  private readonly additionalOrientationStates = new Map<AdditionalOrientationType, OrientationEditorState>(
    this.additionalOrientationSections.map(section => [section.type, this.createOrientationEditorState()])
  );
  readonly patentEditor = ClassicEditor;
  private patentEditorInstance: { setData(data: string): void } | null = null;
  readonly utilityModelEditor = ClassicEditor;
  private utilityModelEditorInstance: { setData(data: string): void } | null = null;
  readonly patentEditorConfig = {
    licenseKey: 'GPL',
    plugins: [Essentials, Paragraph, Heading, Bold, Italic, Underline, Strikethrough, RemoveFormat, Alignment, List, Link, Image, ImageInsert, FindAndReplace, SourceEditing],
    toolbar: ['undo', 'redo', '|', 'heading', '|', 'bold', 'italic', 'underline', 'strikethrough', '|', 'removeFormat', '|', 'alignment', '|', 'bulletedList', 'numberedList', 'link', 'insertImage', '|', 'findAndReplace', '|', 'sourceEditing'],
    link: {
      decorators: {
        openInNewTab: {
          mode: 'manual' as const,
          label: 'Abrir en una pestaña nueva',
          attributes: {
            target: '_blank',
            rel: 'noopener noreferrer'
          }
        }
      }
    },
    image: {
      insert: {
        integrations: ['insertImageViaUrl']
      }
    }
  };
  readonly additionalOrientationEditor = ClassicEditor;
  readonly legalAdminEditor = ClassicEditor;
  private legalAdminEditorInstance: { setData(data: string): void } | null = null;
  readonly legalAdminEditorConfig: EditorConfig = {
    licenseKey: 'GPL',
    plugins: [Essentials, Paragraph, Heading, Bold, Italic, Underline, List, Link],
    toolbar: ['undo', 'redo', '|', 'heading', '|', 'bold', 'italic', 'underline', '|', 'bulletedList', 'numberedList', 'link'],
    heading: {
      options: [
        { model: 'paragraph', title: 'Párrafo', class: 'ck-heading_paragraph' },
        { model: 'heading1', view: 'h2', title: 'Título 2', class: 'ck-heading_heading1' },
        { model: 'heading2', view: 'h3', title: 'Título 3', class: 'ck-heading_heading2' },
        { model: 'heading3', view: 'h4', title: 'Título 4', class: 'ck-heading_heading3' }
      ]
    },
    link: {
      defaultProtocol: 'https://',
      allowedProtocols: ['https'],
      decorators: {
        openInNewTab: {
          mode: 'automatic' as const,
          callback: (url: string | null) => /^https:\/\//i.test(url ?? ''),
          attributes: { target: '_blank', rel: 'noopener noreferrer' }
        }
      }
    }
  };
  readonly loading = signal(false);
  readonly analysesLoading = signal(false);
  readonly saving = signal(false);
  readonly registrationModal = signal<'registering' | 'success' | null>(null);
  readonly errorMessage = signal('');
  readonly editErrorMessage = signal('');
  readonly analysesError = signal('');
  readonly editingUserId = signal<number | null>(null);
  readonly editingUserStatus = signal('A');
  readonly editingUserType = signal('STANDARD');
  readonly editingOriginalUserType = signal('STANDARD');
  readonly showAdminPassword = signal(false);
  readonly showEditModal = signal(false);
  readonly adminSection = signal<'users' | 'predictions' | 'profile' | 'settings'>('predictions');
  readonly view = signal<'home' | 'registration' | 'login' | 'standard-analysis' | 'standard-result' | 'admin-login' | 'admin' | 'legal'>('home');
  readonly standardSessionAnalysisLimit = standardPredictionLimit;
  readonly checkingDocument = signal(false);
  readonly standardAccessPending = signal(false);
  readonly adminLoginPending = signal(false);
  readonly adminLoginInline = signal(false);
  readonly authenticating = signal(false);
  readonly adminAuthenticated = signal(false);
  readonly navigationPending = signal<'admin' | 'predictions' | 'exit' | null>(null);
  readonly exitError = signal('');
  readonly accessMessage = signal('');
  readonly savingProfile = signal(false);
  readonly profileMessage = signal('');
  readonly savingPassword = signal(false);
  readonly passwordMessage = signal('');
  readonly passwordSuccessModal = signal(false);
  readonly predictionLimitModal = signal(false);
  readonly adminProfile = signal<User | null>(null);
  readonly submittingAnalysis = signal(false);
  readonly analysisMessage = signal('');
  readonly analysisResult = signal<AnalysisResponse | null>(null);
  readonly diagnosticReport = signal<DiagnosticReport | null>(null);
  readonly analysisGuidance = signal<AnalysisGuidanceResponse | null>(null);
  readonly nextStepsModal = signal<{ modality: string; contentHtml: string | null } | null>(null);
  readonly reportLoadError = signal('');
  readonly downloadingReportPdf = signal(false);
  readonly reportPdfError = signal('');
  readonly selectedPdf = signal<File | null>(null);
  readonly pdfErrorMessage = signal('');
  readonly pdfAnalysisLimits = signal<PdfAnalysisLimits | null>(null);
  readonly pdfLimitsLoading = signal(false);
  readonly pdfLimitsError = signal('');
  readonly selectedAudio = signal<File | null>(null);
  readonly selectedImage = signal<File | null>(null);
  readonly imageErrorMessage = signal('');
  readonly pendingAnalysisId = signal<string | null>(null);
  readonly canResumePendingAnalysis = signal(false);
  readonly recordingAudio = signal(false);
  readonly recordingMilliseconds = signal(0);
  private mediaRecorder: MediaRecorder | null = null;
  private recordingStream: MediaStream | null = null;
  private recordingChunks: Blob[] = [];
  private recordingTimer: number | null = null;
  private recordingLimitTimer: number | null = null;
  private analysisFailureLogoutTimer: number | null = null;
  private recordingStartedAt = 0;
  private pendingAnalysisIntent: PendingAnalysisIntent | null = null;
  private exampleAnalysisSequence = 0;

  constructor() {
    const currentPath = this.document.location.pathname.replace(/\/+$/, '') || '/';
    if (currentPath === '/registro') {
      this.showRegistration();
    } else if (currentPath === '/iniciar-sesion') {
      this.showLogin();
    } else if (currentPath === '/predicciones') {
      this.view.set('standard-analysis');
    } else if (currentPath.endsWith('/terminos-y-privacidad')) {
      this.view.set('legal');
      this.loadPublicLegalDocument();
    }
    this.router.events.pipe(
      filter((event): event is NavigationEnd => event instanceof NavigationEnd),
      takeUntilDestroyed()
    ).subscribe(event => {
      const path = event.urlAfterRedirects.split(/[?#]/, 1)[0].replace(/\/+$/, '') || '/';
      if (path === '/registro' && this.view() !== 'registration') {
        this.showRegistration();
      } else if (path === '/iniciar-sesion' && this.view() !== 'login') {
        this.showLogin();
      } else if (path === '/predicciones' && this.view() !== 'standard-analysis') {
        this.view.set('standard-analysis');
      } else if (path === '/panel-administrador') {
        if (this.adminAuthenticated()) {
          if (this.view() !== 'admin') {
            this.showAdminPanel();
          }
        } else {
          this.showHome();
          void this.router.navigateByUrl('/', { replaceUrl: true });
        }
      } else if (
        path === '/' &&
        ['registration', 'login', 'standard-analysis', 'standard-result', 'admin'].includes(this.view())
      ) {
        this.showHome();
      }
      if (
        path === '/' ||
        path === '/registro' ||
        path === '/iniciar-sesion' ||
        path === '/predicciones' ||
        path === '/panel-administrador'
      ) {
        this.scrollToTop();
      }
    });
    this.accessForm.controls.doiType.valueChanges.subscribe(() => this.accessForm.controls.doi.updateValueAndValidity());
    this.userForm.controls.doiType.valueChanges.subscribe(() => this.userForm.controls.doi.updateValueAndValidity());
    this.analysisForm.controls.description.valueChanges.subscribe(() => this.refreshPendingAnalysisResumeState());

    const adminIdentity = this.userService.getAdminIdentity();
    if (adminIdentity) {
      this.accessForm.setValue(adminIdentity);
      this.adminAuthenticated.set(true);
      this.adminSection.set(this.consumeAdminSettingsReloadTarget());
      this.view.set('admin');
      this.userService.findByDoi(adminIdentity.doi).subscribe({
        next: admin => {
          if (admin.userType?.toUpperCase() !== 'ADMIN' || admin.doiType !== adminIdentity.doiType) {
            this.logout();
            return;
          }

          this.adminProfile.set(admin);
          if (this.adminSection() === 'profile') {
            this.loadProfileForm();
          }
          this.loadUsers(0);
          if (this.adminSection() === 'predictions') {
            this.loadAnalyses();
          } else if (this.adminSection() === 'settings') {
            this.loadReportDisclaimers();
            this.loadPatentOrientationGuide();
            this.loadAdminLegalDocument();
          }
        },
        error: () => this.logout()
      });
    }

    if (
      currentPath === '/' ||
      currentPath === '/registro' ||
      currentPath === '/iniciar-sesion' ||
      currentPath === '/predicciones' ||
      currentPath === '/panel-administrador'
    ) {
      this.scrollToTop();
    }
  }

  readonly currentAdmin = computed<User | null>(() => {
    const authenticatedAdmin = this.adminProfile();
    if (authenticatedAdmin) {
      return authenticatedAdmin;
    }

    const { doi, doiType } = this.accessForm.getRawValue();
    return this.users().find(user =>
      user.userType?.toUpperCase() === 'ADMIN'
      && user.doi === doi
      && user.doiType === doiType
    ) ?? null;
  });

  readonly adminSettingsViewModel = computed<AdminSettingsViewModel>(() => {
    const toViewState = (state: OrientationEditorState): OrientationViewState => ({
      shortDescription: state.shortDescription(),
      shortDescriptionInvalid: state.shortDescriptionInvalid(),
      canSave: state.canSave(),
      hasChanges: state.hasChanges(),
      saving: state.saving(),
      message: state.message(),
      error: state.error(),
      latestGuide: state.latestGuide(),
      savedDraft: state.savedDraft(),
      activating: state.activating(),
      showPublishModal: state.showPublishModal()
    });

    return {
      patent: {
        shortDescription: this.patentOrientationShortDescription(),
        shortDescriptionInvalid: this.patentOrientationShortDescriptionInvalid(),
        canSave: this.patentOrientationCanSave(),
        hasChanges: this.hasPatentOrientationChanges(),
        saving: this.savingPatentOrientation(),
        message: this.patentOrientationMessage(),
        error: this.patentOrientationError(),
        latestGuide: this.latestPatentGuide(),
        savedDraft: this.savedPatentOrientationDraft(),
        activating: this.activatingPatentOrientation(),
        showPublishModal: this.showPublishPatentOrientationModal()
      },
      utility: {
        shortDescription: this.utilityModelOrientationShortDescription(),
        shortDescriptionInvalid: this.utilityModelOrientationShortDescriptionInvalid(),
        canSave: this.utilityModelOrientationCanSave(),
        hasChanges: this.hasUtilityModelOrientationChanges(),
        saving: this.savingUtilityModelOrientation(),
        message: this.utilityModelOrientationMessage(),
        error: this.utilityModelOrientationError(),
        latestGuide: this.latestUtilityModelGuide(),
        savedDraft: this.savedUtilityModelOrientationDraft(),
        activating: this.activatingUtilityModelOrientation(),
        showPublishModal: this.showPublishUtilityModelOrientationModal()
      },
      additional: this.additionalOrientationSections.map(section => ({
        type: section.type,
        label: section.label,
        state: toViewState(this.orientationState(section.type))
      })),
      legal: {
        loading: this.legalAdminLoading(),
        title: this.legalAdminTitle(),
        content: this.legalAdminHtml(),
        saving: this.legalAdminSaving(),
        document: this.legalAdminDocument(),
        message: this.legalAdminMessage(),
        error: this.legalAdminError(),
        hasChanges: this.legalAdminHasChanges()
      },
      disclaimer: {
        loading: this.settingsLoading(),
        error: this.settingsError(),
        loaded: this.settingsLoaded(),
        title: this.disclaimerTitle(),
        content: this.disclaimerContent(),
        message: this.disclaimerDraftMessage(),
        draftError: this.disclaimerDraftError(),
        savedDraft: this.savedDisclaimerDraft(),
        hasChanges: this.hasUnsavedDisclaimerChanges(),
        saving: this.savingDisclaimerDraft(),
        activating: this.activatingDisclaimer(),
        activationMessage: this.disclaimerActivationMessage(),
        activationError: this.disclaimerActivationError(),
        showPublishModal: this.showPublishDisclaimerModal(),
        latest: this.latestReportDisclaimer()
      }
    };
  });

  readonly accessForm = this.fb.nonNullable.group({
    doiType: ['DNI', [Validators.required]],
    doi: ['', [Validators.required, this.documentValidator.bind(this)]]
  });

  readonly loginForm = this.fb.nonNullable.group({
    password: ['', [Validators.required]]
  });

  readonly userForm = this.fb.nonNullable.group({
    firstName: ['', [Validators.required, Validators.maxLength(25)]],
    paternalLastName: ['', [Validators.required, Validators.maxLength(25)]],
    maternalLastName: ['', [Validators.required, Validators.maxLength(25)]],
    doi: ['', [Validators.required, this.documentValidator.bind(this)]],
    doiType: ['', [Validators.required]],
    birthDate: ['', [Validators.required, this.dateValidator]],
    gender: ['', [Validators.required]],
    email: ['', [Validators.required, Validators.email]],
    mobilePhone: ['', [Validators.required, Validators.maxLength(15), this.mobilePhoneValidator]],
    profession: ['', [Validators.required]],
    password: [''],
    termsAccepted: [false, [Validators.requiredTrue]]
  });

  readonly profileForm = this.fb.nonNullable.group({
    firstName: ['', [Validators.required, Validators.maxLength(25)]],
    paternalLastName: ['', [Validators.required, Validators.maxLength(25)]],
    maternalLastName: ['', [Validators.required, Validators.maxLength(25)]],
    birthDate: ['', [Validators.required, this.dateValidator]],
    gender: ['', [Validators.required]],
    email: ['', [Validators.required, Validators.email]],
    mobilePhone: ['', [Validators.required, Validators.maxLength(15), this.mobilePhoneValidator]],
    profession: ['', [Validators.required]]
  });

  readonly securityForm = this.fb.nonNullable.group({
    password: [''],
    confirmPassword: ['']
  }, { validators: this.passwordMatchValidator });

  readonly analysisForm = this.fb.nonNullable.group({
    description: ['', [Validators.required, this.minimumWordsValidator(50), this.maximumWordsValidator(5000)]]
  });

  private minimumWordsValidator(minimum: number) {
    return (control: AbstractControl): ValidationErrors | null => {
      const value = String(control.value ?? '').trim();
      if (!value) {
        return null;
      }
      const wordCount = value.split(/\s+/).filter(Boolean).length;
      return wordCount >= minimum ? null : { minimumWords: { required: minimum, actual: wordCount } };
    };
  }

  private maximumWordsValidator(maximum: number) {
    return (control: AbstractControl): ValidationErrors | null => {
      const value = String(control.value ?? '').trim();
      if (!value) {
        return null;
      }
      const wordCount = value.split(/\s+/).filter(Boolean).length;
      return wordCount <= maximum ? null : { maximumWords: { required: maximum, actual: wordCount } };
    };
  }

  private documentValidator(control: AbstractControl): ValidationErrors | null {
    if (!control.value) {
      return null;
    }

    const doiType = control.parent?.get('doiType')?.value;
    const pattern = doiType === 'DNI' ? /^\d{8}$/ : /^[A-Za-z0-9]{6,11}$/;
    return pattern.test(control.value) ? null : { doiFormat: true };
  }

  private passwordMatchValidator(control: AbstractControl): ValidationErrors | null {
    const password = control.get('password')?.value ?? '';
    const confirmPassword = control.get('confirmPassword')?.value ?? '';
    return password === confirmPassword ? null : { passwordMismatch: true };
  }

  private dateValidator(control: AbstractControl): ValidationErrors | null {
    if (!control.value) {
      return null;
    }

    return /^(?:\d{4}-\d{2}-\d{2}|\d{2}\/\d{2}\/\d{4})$/.test(control.value)
      ? null
      : { dateFormat: true };
  }

  private mobilePhoneValidator(control: AbstractControl): ValidationErrors | null {
    if (!control.value) {
      return null;
    }

    const normalized = String(control.value).replace(/\s/g, '');
    const isValid = /^\d{9}$/.test(normalized)
      || /^\+51\d{9}$/.test(normalized);
    return isValid ? null : { mobilePhoneFormat: true };
  }

  sanitizeMobilePhone(event: Event, control: AbstractControl): void {
    const input = event.target as HTMLInputElement;
    const hasLeadingPlus = input.value.trimStart().startsWith('+');
    const sanitized = `${hasLeadingPlus ? '+' : ''}${input.value
      .replace(/\+/g, '')
      .replace(/[^\d ]/g, '')
      .trimStart()}`;

    if (input.value !== sanitized) {
      input.value = sanitized;
      control.setValue(sanitized, { emitEvent: false });
    }
  }

  sanitizeDni(event: Event, control: AbstractControl): void {
    const input = event.target as HTMLInputElement;
    const sanitized = input.value.replace(/\D/g, '').slice(0, 8);
    if (input.value !== sanitized) {
      input.value = sanitized;
      control.setValue(sanitized, { emitEvent: false });
    }
  }

  private toDateInputValue(date: string): string {
    const match = /^(\d{2})\/(\d{2})\/(\d{4})$/.exec(date);
    return match ? `${match[3]}-${match[2]}-${match[1]}` : date.slice(0, 10);
  }

  private toBackendDate(date: string): string {
    const isoMatch = /^(\d{4})-(\d{2})-(\d{2})$/.exec(date);
    return isoMatch ? `${isoMatch[3]}/${isoMatch[2]}/${isoMatch[1]}` : date;
  }

  identifyDocument(fromLoginPage = false): void {
    if (this.accessForm.invalid) {
      this.accessForm.markAllAsTouched();
      return;
    }

    const { doi, doiType } = this.accessForm.getRawValue();
    const accessStartedAt = Date.now();
    this.checkingDocument.set(true);
    this.standardAccessPending.set(false);
    this.standardAccessState.set('IDENTIFYING');
    this.accessMessage.set('');
    this.userService.identify(doi, doiType).subscribe({
      next: ({ registered, passwordRequired, active }) => {
        this.standardAccessPending.set(registered && !passwordRequired);
        this.finishAccess(accessStartedAt, () => {
          if (registered && active === false) {
            this.standardAccessState.set('UNIDENTIFIED');
            this.accessMessage.set('Usuario inactivo');
          } else if (passwordRequired) {
            this.standardAccessState.set('UNIDENTIFIED');
            this.loginForm.reset({ password: '' });
            if (fromLoginPage) {
              this.adminLoginInline.set(true);
            } else {
              this.adminLoginPending.set(true);
            }
          } else if (!registered) {
            this.standardAccessState.set('UNIDENTIFIED');
            this.accessMessage.set('Usuario no registrado');
          } else {
            this.createStandardSession(doi, doiType);
            return;
          }
          this.standardAccessPending.set(false);
          this.checkingDocument.set(false);
        });
      },
      error: () => {
        this.finishAccess(accessStartedAt, () => {
          this.standardAccessState.set('UNIDENTIFIED');
          this.standardAccessPending.set(false);
          this.accessMessage.set('No pudimos verificar el documento. Inténtalo nuevamente.');
          this.checkingDocument.set(false);
        });
      }
    });
  }

  private finishAccess(startedAt: number, complete: () => void): void {
    const remainingMinimumTime = Math.max(0, 500 - (Date.now() - startedAt));
    setTimeout(complete, remainingMinimumTime);
  }

  private createStandardSession(doi: string, doiType: string, afterRegistration = false): void {
    this.standardAccessState.set('SESSION_CREATING');
    this.standardAccessPending.set(true);
    this.standardSessionService.createSession(doi, doiType).subscribe({
      next: session => {
        this.checkingDocument.set(false);
        this.standardAccessPending.set(false);
        this.saving.set(false);
        if (afterRegistration) {
          this.registrationModal.set('success');
          window.setTimeout(() => {
            this.registrationModal.set(null);
            this.finishStandardSessionAccess(session);
          }, 800);
          return;
        }
        this.finishStandardSessionAccess(session);
      },
      error: error => {
        this.checkingDocument.set(false);
        this.standardAccessPending.set(false);
        this.saving.set(false);
        this.registrationModal.set(null);
        this.standardAccessState.set('UNIDENTIFIED');
        if (this.apiErrorCode(error) === 'STANDARD_REGISTRATION_REQUIRED') {
          this.accessMessage.set('Completa tu registro antes de iniciar una sesión.');
        } else {
          this.accessMessage.set('No se pudo iniciar tu sesión. Inténtalo nuevamente.');
        }
        if (afterRegistration) {
          this.view.set('registration');
        }
      }
    });
  }

  private finishStandardSessionAccess(session: StandardSessionResponse): void {
    this.resetStandardPredictionCount();
    this.analysisMessage.set('');
    this.analysisResult.set(null);
    this.diagnosticReport.set(null);
    this.analysisGuidance.set(null);
    this.view.set('standard-analysis');
    void this.router.navigateByUrl('/predicciones');
    this.loadPdfAnalysisLimits();
    this.scrollToTop();
    if (session.consentRequired) {
      this.loadConsentDocument();
      return;
    }
    this.standardAccessState.set('READY');
  }

  private loadConsentDocument(message = ''): void {
    this.standardAccessState.set('CONSENT_REQUIRED');
    this.legalLoading.set(true);
    this.legalError.set('');
    this.consentMessage.set(message);
    this.consentChecked.set(false);
    this.legalDocumentService.getCurrent().subscribe({
      next: document => {
        this.legalDocument.set(document);
        this.legalLoading.set(false);
      },
      error: () => {
        this.legalDocument.set(null);
        this.legalLoading.set(false);
        this.standardAccessState.set('BLOCKED');
        this.legalError.set('Los Términos de uso y la Política de Privacidad aún no están disponibles. Inténtalo nuevamente más tarde.');
      }
    });
  }

  updateConsentChecked(event: Event): void {
    this.consentChecked.set((event.target as HTMLInputElement).checked);
    this.consentMessage.set('');
  }

  acceptLegalDocument(): void {
    const document = this.legalDocument();
    if (!document || !this.consentChecked() || this.consentSaving()) {
      return;
    }

    this.consentSaving.set(true);
    this.consentMessage.set('');
    this.standardSessionService.accept(document.contentHash).subscribe({
      next: response => {
        this.consentSaving.set(false);
        if (!response.consentRequired) {
          this.standardAccessState.set('READY');
          this.consentChecked.set(false);
          this.consentMessage.set('');
          return;
        }
        this.standardAccessState.set('CONSENT_REQUIRED');
        this.consentMessage.set('Todavía es necesario aceptar el documento vigente para continuar.');
      },
      error: error => {
        this.consentSaving.set(false);
        const code = this.apiErrorCode(error);
        if (code === 'LEGAL_DOCUMENT_CHANGED') {
          this.loadConsentDocument('Los Términos de uso y la Política de Privacidad fueron actualizados. Revísalos nuevamente antes de continuar.');
        } else if (code === 'STANDARD_SESSION_REQUIRED') {
          this.handleExpiredStandardSession();
        } else {
          this.consentMessage.set('No se pudo registrar tu aceptación. Inténtalo nuevamente.');
        }
      }
    });
  }

  rejectLegalDocument(): void {
    const document = this.legalDocument();
    if (!document || this.consentSaving()) {
      return;
    }

    this.consentSaving.set(true);
    this.consentMessage.set('');
    this.standardSessionService.reject(document.contentHash).subscribe({
      next: () => {
        this.consentSaving.set(false);
        this.consentChecked.set(false);
        this.standardAccessState.set('BLOCKED');
        this.consentMessage.set('Para utilizar IDENTIPAT-IA es necesario aceptar los Términos de uso y la Política de Privacidad vigentes.');
      },
      error: error => {
        this.consentSaving.set(false);
        const code = this.apiErrorCode(error);
        if (code === 'LEGAL_DOCUMENT_CHANGED') {
          this.loadConsentDocument('Los Términos de uso y la Política de Privacidad fueron actualizados. Revísalos nuevamente antes de continuar.');
        } else if (code === 'STANDARD_SESSION_REQUIRED') {
          this.handleExpiredStandardSession();
        } else {
          this.consentMessage.set('No se pudo registrar tu decisión. Inténtalo nuevamente.');
        }
      }
    });
  }

  reviewLegalDocument(): void {
    if (!this.legalDocument()) {
      this.loadConsentDocument();
      return;
    }
    this.consentChecked.set(false);
    this.consentMessage.set('');
    this.standardAccessState.set('CONSENT_REQUIRED');
  }

  private scrollToTop(): void {
    const view = this.document.defaultView;
    view?.scrollTo({ top: 0, left: 0, behavior: 'auto' });
    view?.setTimeout(() => {
      view.scrollTo({ top: 0, left: 0, behavior: 'auto' });
    }, 0);
  }

  backHome(): void {
    this.showHome();
    void this.router.navigateByUrl('/');
  }

  private showHome(): void {
    this.cancelAnalysisFailureLogout();
    this.view.set('home');
    this.adminLoginPending.set(false);
    this.adminLoginInline.set(false);
    this.accessMessage.set('');
    this.loginForm.reset({ password: '' });
    this.scrollToTop();
  }

  exitSession(): void {
    this.accessForm.reset({ doiType: 'DNI', doi: '' });
    this.analysisForm.reset({ description: '' });
    this.analysisMessage.set('');
    this.analysisResult.set(null);
    this.diagnosticReport.set(null);
    this.analysisGuidance.set(null);
    this.reportLoadError.set('');
    this.clearStandardState();
    this.backHome();
  }

  exitAnalysis(): void {
    this.exitWithSessionClose(() => this.backHome());
  }

  exitResult(): void {
    this.exitWithSessionClose(() => this.exitSession());
  }

  private exitWithSessionClose(navigate: () => void): void {
    if (this.adminAuthenticated()) {
      this.scheduleNavigation('exit', navigate);
      return;
    }

    if (this.navigationPending()) {
      return;
    }

    this.navigationPending.set('exit');
    this.exitError.set('');
    this.standardSessionService.closeSession().subscribe({
      next: () => {
        this.navigationPending.set(null);
        this.clearStandardState();
        navigate();
      },
      error: () => {
        this.navigationPending.set(null);
        this.exitError.set('No se pudo cerrar la sesión. Comprueba tu conexión e inténtalo nuevamente.');
      }
    });
  }

  openRegistration(): void {
    this.showRegistration();
    void this.router.navigateByUrl('/registro');
  }

  private showRegistration(): void {
    this.cancelEdit();
    this.accessMessage.set('');
    this.userForm.controls.doiType.setValue('DNI');
    this.userForm.controls.termsAccepted.setValue(false);
    this.userForm.controls.termsAccepted.markAsUntouched();
    this.view.set('registration');
    this.loadLegalDocumentForRegistration();
    this.scrollToTop();
  }

  openLogin(): void {
    this.showLogin();
    void this.router.navigateByUrl('/iniciar-sesion');
  }

  closeAdminLogin(): void {
    this.adminLoginPending.set(false);
    this.adminLoginInline.set(false);
    this.loginForm.reset({ password: '' });
    this.accessMessage.set('');
  }

  private showLogin(): void {
    this.accessMessage.set('');
    this.adminLoginPending.set(false);
    this.adminLoginInline.set(false);
    this.view.set('login');
    this.scrollToTop();
  }

  startNewAnalysis(): void {
    if (!this.adminAuthenticated() && this.standardPredictionCount() >= standardPredictionLimit) {
      this.predictionLimitModal.set(true);
      return;
    }
    this.analysisForm.reset({ description: '' });
    this.analysisMessage.set('');
    this.analysisResult.set(null);
    this.diagnosticReport.set(null);
    this.analysisGuidance.set(null);
    this.reportLoadError.set('');
    this.selectedPdf.set(null);
    this.selectedAudio.set(null);
    this.selectedImage.set(null);
    this.imageErrorMessage.set('');
    this.clearPendingAnalysisIntent();
    if (!this.adminAuthenticated()) {
      this.standardAccessState.set('READY');
    }
    this.view.set('standard-analysis');
    void this.router.navigateByUrl('/predicciones');
    this.loadPdfAnalysisLimits();
    this.scrollToTop();
  }

  closePredictionLimitModal(): void {
    this.predictionLimitModal.set(false);
    this.removeStandardPredictionCount();
    this.clearStandardState();
    this.accessForm.reset({ doiType: 'DNI', doi: '' });
    this.view.set('home');
    this.scrollToTop();
  }

  cancelRegistration(): void {
    this.cancelEdit();
    this.backHome();
  }

  loginAdmin(): void {
    if (this.accessForm.invalid || this.loginForm.invalid) {
      this.accessForm.markAllAsTouched();
      this.loginForm.markAllAsTouched();
      return;
    }

    const { doi } = this.accessForm.getRawValue();
    const { password } = this.loginForm.getRawValue();
    const accessStartedAt = Date.now();
    this.authenticating.set(true);
    this.accessMessage.set('');
    this.userService.login(doi, password).subscribe({
      next: ({ accessToken }) => {
        this.finishAccess(accessStartedAt, () => {
          const { doiType } = this.accessForm.getRawValue();
          this.userService.setAccessToken(accessToken, doi, doiType);
          this.authenticating.set(false);
          this.adminLoginPending.set(false);
          this.adminLoginInline.set(false);
          this.adminAuthenticated.set(true);
          this.analysisForm.reset({ description: '' });
          this.analysisMessage.set('');
          this.view.set('standard-analysis');
          void this.router.navigateByUrl('/predicciones');
          this.loadPdfAnalysisLimits();
          this.scrollToTop();
        });
      },
      error: () => {
        this.finishAccess(accessStartedAt, () => {
          this.accessMessage.set('Documento o contraseña incorrectos.');
          this.authenticating.set(false);
        });
      }
    });
  }

  logout(): void {
    this.userService.clearAccessToken();
    this.adminAuthenticated.set(false);
    this.adminProfile.set(null);
    this.users.set([]);
    this.analyses.set([]);
    this.cancelEdit();
    this.adminSection.set('users');
    this.profileMessage.set('');
    this.backHome();
  }

  openAdminPanel(): void {
    if (!this.adminAuthenticated() || this.navigationPending()) {
      return;
    }

    this.navigationPending.set('admin');
    window.setTimeout(() => {
      this.navigationPending.set(null);
      if (!this.adminAuthenticated()) {
        return;
      }
      void this.router.navigateByUrl('/panel-administrador');
      this.showAdminPanel();
    }, 500);
  }

  private showAdminPanel(): void {
    this.setAdminSection('predictions');
    this.view.set('admin');
    this.loadUsers(0);
    this.loadAdminProfile();
    this.scrollToTop();
  }

  openPredictions(): void {
    this.scheduleNavigation('predictions', () => this.startNewAnalysis());
  }

  private scheduleNavigation(
    destination: 'admin' | 'predictions' | 'exit',
    navigate: () => void
  ): void {
    if (this.navigationPending()) {
      return;
    }

    this.navigationPending.set(destination);
    window.setTimeout(() => {
      this.navigationPending.set(null);
      navigate();
    }, 500);
  }

  setAdminSection(section: 'users' | 'predictions' | 'profile' | 'settings'): void {
    this.adminSection.set(section);
    if (section === 'predictions') {
      this.loadAnalyses();
    } else if (section === 'profile') {
      if (this.currentAdmin()) {
        this.loadProfileForm();
      } else {
        this.loadAdminProfile();
      }
    } else if (section === 'settings' && !this.settingsLoaded() && !this.settingsLoading()) {
      this.loadReportDisclaimers();
      this.loadPatentOrientationGuide();
      this.loadAdminLegalDocument();
    }
  }

  handleAdminPredictionsAction(action: AdminPredictionsAction): void {
    switch (action.type) {
      case 'download': this.downloadAnalysesCsv(); break;
      case 'refresh': this.loadAnalyses(); break;
      case 'search': this.searchAnalyses(); break;
      case 'searchChange': this.updateAnalysisSearch(action.event); break;
      case 'dateFromChange': this.updateAnalysisFrom(action.event); break;
      case 'dateToChange': this.updateAnalysisTo(action.event); break;
      case 'pageSizeChange': this.changeAnalysisPageSize(action.event); break;
      case 'pageChange': this.changeAnalysisPage(action.page); break;
    }
  }

  handleAdminUsersAction(action: AdminUsersAction): void {
    switch (action.type) {
      case 'search': this.searchUsers(); break;
      case 'searchChange': this.updateUserSearch(action.event); break;
      case 'statusChange':
        this.userStatus.set((action.event.target as HTMLSelectElement).value);
        this.loadUsers(0);
        break;
      case 'typeChange':
        this.userType.set((action.event.target as HTMLSelectElement).value);
        this.loadUsers(0);
        break;
      case 'pageSizeChange': this.changeUserPageSize(action.event); break;
      case 'download': this.downloadUsersCsv(); break;
      case 'refresh': this.loadUsers(); break;
      case 'pageChange': this.changeUserPage(action.page); break;
      case 'edit': this.startEdit(action.user); break;
    }
  }

  handleAdminSettingsAction(action: SettingsAction): void {
    const event = action.event as Event;
    const editorEvent = action.event as { editor: { getData(): string } };
    const editor = action.editor;

    switch (action.type) {
      case 'patentShortDescription': this.updatePatentOrientationShortDescription(event); break;
      case 'patentEditorReady': if (editor) this.onPatentEditorReady(editor); break;
      case 'patentHtml': this.updatePatentOrientationHtml(editorEvent); break;
      case 'savePatent': this.savePatentOrientationDraft(); break;
      case 'openPatentPublish': this.openPublishPatentOrientationModal(); break;
      case 'closePatentPublish': this.closePublishPatentOrientationModal(); break;
      case 'activatePatent': this.activatePatentOrientationDraft(); break;
      case 'utilityShortDescription': this.updateUtilityModelOrientationShortDescription(event); break;
      case 'utilityEditorReady': if (editor) this.onUtilityModelEditorReady(editor); break;
      case 'utilityHtml': this.updateUtilityModelOrientationHtml(editorEvent); break;
      case 'saveUtility': this.saveUtilityModelOrientationDraft(); break;
      case 'openUtilityPublish': this.openPublishUtilityModelOrientationModal(); break;
      case 'closeUtilityPublish': this.closePublishUtilityModelOrientationModal(); break;
      case 'activateUtility': this.activateUtilityModelOrientationDraft(); break;
      case 'additionalShortDescription':
        if (action.sectionType) this.updateAdditionalOrientationShortDescription(action.sectionType, event);
        break;
      case 'additionalEditorReady':
        if (action.sectionType && editor) this.onAdditionalOrientationEditorReady(action.sectionType, editor);
        break;
      case 'additionalHtml':
        if (action.sectionType) this.updateAdditionalOrientationHtml(action.sectionType, editorEvent);
        break;
      case 'saveAdditional':
        if (action.sectionType) this.saveAdditionalOrientationDraft(action.sectionType);
        break;
      case 'openAdditionalPublish':
        if (action.sectionType) this.openPublishAdditionalOrientationModal(action.sectionType);
        break;
      case 'closeAdditionalPublish':
        if (action.sectionType) this.closePublishAdditionalOrientationModal(action.sectionType);
        break;
      case 'activateAdditional':
        if (action.sectionType) this.activateAdditionalOrientationDraft(action.sectionType);
        break;
      case 'legalTitle': this.updateLegalAdminTitle(event); break;
      case 'legalEditorReady': if (editor) this.onLegalAdminEditorReady(editor); break;
      case 'legalHtml': this.updateLegalAdminHtml(editorEvent); break;
      case 'saveLegal': this.saveAdminLegalDocument(); break;
      case 'retryDisclaimer': this.loadReportDisclaimers(); break;
      case 'disclaimerTitle': this.updateDisclaimerTitle(event); break;
      case 'disclaimerContent': this.updateDisclaimerContent(event); break;
      case 'saveDisclaimer': this.saveDisclaimerDraft(); break;
      case 'openDisclaimerPublish': this.openPublishDisclaimerModal(); break;
      case 'closeDisclaimerPublish': this.closePublishDisclaimerModal(); break;
      case 'publishDisclaimer': this.publishDisclaimerDraft(); break;
    }
  }

  loadReportDisclaimers(): void {
    if (this.hasUnsavedDisclaimerChanges() || this.savingDisclaimerDraft() || this.activatingDisclaimer()) {
      return;
    }

    this.settingsLoading.set(true);
    this.settingsError.set('');
    this.adminReportDisclaimerService.getAll(this.userService.getAccessToken()).subscribe({
      next: disclaimers => {
        const latestDisclaimer = disclaimers.reduce<ReportDisclaimer | null>(
          (latest, disclaimer) => !latest || disclaimer.version > latest.version ? disclaimer : latest,
          null
        );
        this.latestReportDisclaimer.set(latestDisclaimer);
        this.disclaimerTitle.set(latestDisclaimer?.title ?? '');
        this.savedDisclaimerTitle.set(latestDisclaimer?.title ?? '');
        this.disclaimerContent.set(latestDisclaimer?.content ?? '');
        this.savedDisclaimerContent.set(latestDisclaimer?.content ?? '');
        this.savedDisclaimerDraft.set(latestDisclaimer?.status === 'DRAFT' ? latestDisclaimer : null);
        this.disclaimerDraftMessage.set('');
        this.disclaimerDraftError.set('');
        this.disclaimerActivationMessage.set('');
        this.disclaimerActivationError.set('');
        this.settingsLoaded.set(true);
        this.settingsLoading.set(false);
      },
      error: () => {
        this.settingsError.set('No se pudieron cargar los disclaimers. Inténtalo nuevamente.');
        this.settingsLoading.set(false);
      }
    });
  }

  loadPublicLegalDocument(): void {
    this.legalLoading.set(true);
    this.legalError.set('');
    this.legalDocumentService.getCurrent().subscribe({
      next: document => {
        this.legalDocument.set(document);
        this.legalLoading.set(false);
      },
      error: () => {
        this.legalDocument.set(null);
        this.legalLoading.set(false);
        this.legalError.set('Los Términos de uso y la Política de Privacidad aún no están disponibles. Inténtalo nuevamente más tarde.');
      }
    });
  }

  private loadLegalDocumentForRegistration(message = ''): void {
    this.legalLoading.set(true);
    this.legalError.set('');
    this.accessMessage.set(message);
    this.userForm.controls.termsAccepted.setValue(false);
    this.userForm.controls.termsAccepted.markAsUntouched();
    this.userForm.controls.termsAccepted.disable({ emitEvent: false });
    this.legalDocumentService.getCurrent().subscribe({
      next: document => {
        this.legalDocument.set(document);
        this.legalLoading.set(false);
        this.userForm.controls.termsAccepted.enable({ emitEvent: false });
      },
      error: () => {
        this.legalDocument.set(null);
        this.legalLoading.set(false);
        this.userForm.controls.termsAccepted.disable({ emitEvent: false });
        this.legalError.set('Los Términos de uso y la Política de Privacidad aún no están disponibles. Inténtalo nuevamente más tarde.');
      }
    });
  }

  loadAdminLegalDocument(): void {
    if (this.legalAdminLoading() || this.legalAdminSaving()) {
      return;
    }
    this.legalAdminLoading.set(true);
    this.legalAdminError.set('');
    this.legalAdminMessage.set('');
    this.legalDocumentService.getAdminCurrent(this.userService.getAccessToken()).subscribe({
      next: document => {
        this.setAdminLegalDocument(document);
        this.legalAdminLoading.set(false);
      },
      error: error => {
        this.legalAdminLoading.set(false);
        if (error instanceof HttpErrorResponse && error.status === 404
          || this.apiErrorCode(error) === 'LEGAL_DOCUMENT_NOT_FOUND') {
          this.legalAdminDocument.set(null);
          this.legalAdminTitle.set('');
          this.legalAdminHtml.set('');
          this.legalAdminEditorInstance?.setData('');
          this.legalAdminMessage.set('Aún no existe un documento legal. Completa los campos para realizar la primera configuración.');
          return;
        }
        this.legalAdminError.set('No se pudo cargar el documento legal. Inténtalo nuevamente.');
      }
    });
  }

  onLegalAdminEditorReady(editor: { setData(data: string): void }): void {
    this.legalAdminEditorInstance = editor;
    editor.setData(this.legalAdminHtml());
  }

  updateLegalAdminTitle(event: Event): void {
    this.legalAdminTitle.set((event.target as HTMLInputElement).value);
    this.legalAdminMessage.set('');
    this.legalAdminError.set('');
  }

  updateLegalAdminHtml(event: { editor: { getData(): string } }): void {
    this.legalAdminHtml.set(event.editor.getData());
    this.legalAdminMessage.set('');
    this.legalAdminError.set('');
  }

  saveAdminLegalDocument(): void {
    const title = this.legalAdminTitle().trim();
    const contentHtml = this.legalAdminHtml().trim();
    if (this.legalAdminSaving()) {
      return;
    }
    if (!title || !contentHtml) {
      this.legalAdminError.set('Ingresa el título y el contenido del documento legal.');
      return;
    }

    this.legalAdminSaving.set(true);
    this.legalAdminError.set('');
    this.legalAdminMessage.set('');
    this.legalDocumentService.updateAdmin(
      this.userService.getAccessToken(),
      { title, contentHtml }
    ).subscribe({
      next: document => {
        this.setAdminLegalDocument(document);
        this.legalAdminSaving.set(false);
        this.legalAdminMessage.set('Documento legal guardado correctamente.');
      },
      error: () => {
        this.legalAdminSaving.set(false);
        this.legalAdminError.set('No se pudo guardar el documento legal. Revisa el contenido e inténtalo nuevamente.');
      }
    });
  }

  private setAdminLegalDocument(document: LegalDocument): void {
    this.legalAdminDocument.set(document);
    this.legalAdminTitle.set(document.title);
    this.legalAdminHtml.set(document.contentHtml);
    this.legalAdminEditorInstance?.setData(document.contentHtml);
  }

  legalDateLabel(value: string | null | undefined): string {
    if (!value) {
      return 'No disponible';
    }
    const date = new Date(value);
    return Number.isNaN(date.getTime())
      ? 'No disponible'
      : new Intl.DateTimeFormat('es-PE', {
        dateStyle: 'long',
        timeStyle: 'short',
        timeZone: 'America/Lima'
      }).format(date);
  }

  updateDisclaimerTitle(event: Event): void {
    this.disclaimerTitle.set((event.target as HTMLInputElement).value);
    this.disclaimerDraftMessage.set('');
    this.disclaimerDraftError.set('');
    this.disclaimerActivationMessage.set('');
    this.disclaimerActivationError.set('');
  }

  updateDisclaimerContent(event: Event): void {
    this.disclaimerContent.set((event.target as HTMLTextAreaElement).value);
    this.disclaimerDraftMessage.set('');
    this.disclaimerDraftError.set('');
    this.disclaimerActivationMessage.set('');
    this.disclaimerActivationError.set('');
  }

  updatePatentOrientationHtml(event: { editor: { getData(): string } }): void {
    this.patentOrientationHtml.set(this.normalizePatentOrientationHtml(event.editor.getData()));
    this.patentOrientationMessage.set('');
    this.patentOrientationError.set('');
  }

  private normalizePatentOrientationHtml(html: string): string {
    if (!html.trim() || typeof DOMParser === 'undefined') {
      return html;
    }

    const parsedDocument = new DOMParser().parseFromString(`<body>${html}</body>`, 'text/html');
    const allowedElements = new Set(['p', 'h1', 'h2', 'h3', 'h4', 'div', 'strong', 'em', 'u', 's', 'ul', 'ol', 'li', 'a', 'img']);
    const removedContentElements = new Set(['script', 'style', 'iframe', 'object', 'embed', 'template', 'form']);

    Array.from(parsedDocument.body.querySelectorAll('*')).reverse().forEach(element => {
      const elementName = element.tagName.toLowerCase();
      if (elementName === 'br') {
        element.replaceWith(parsedDocument.createTextNode('\u00A0'));
      } else if (removedContentElements.has(elementName)) {
        element.remove();
      } else if (!allowedElements.has(elementName)) {
        while (element.firstChild) {
          element.parentNode?.insertBefore(element.firstChild, element);
        }
        element.remove();
      }
    });

    parsedDocument.body.querySelectorAll('*').forEach(element => {
      const elementName = element.tagName.toLowerCase();
      Array.from(element.attributes).forEach(attribute => {
        const attributeName = attribute.name.toLowerCase();
        if (attributeName === 'data-list-item-id') {
          element.removeAttribute(attribute.name);
          return;
        }

        const allowed = attributeName === 'style'
          || (elementName === 'a' && (attributeName === 'target' || attributeName === 'rel'))
          || (elementName === 'a' && attributeName === 'href')
          || (elementName === 'img' && (attributeName === 'src' || attributeName === 'alt'));
        if (!allowed) {
          element.removeAttribute(attribute.name);
        }
      });

      if (elementName === 'a') {
        const href = element.getAttribute('href');
        if (!href || !this.isAllowedPatentOrientationUrl(href)) {
          element.setAttribute('href', 'https://example.com/');
        }
        if (element.getAttribute('target') === '_blank') {
          element.setAttribute('rel', 'noopener noreferrer');
        } else {
          element.removeAttribute('target');
          element.removeAttribute('rel');
        }
      } else if (elementName === 'img') {
        const src = element.getAttribute('src');
        if (src && !this.isAllowedPatentOrientationUrl(src)) {
          element.removeAttribute('src');
        }
      }
    });
    return parsedDocument.body.innerHTML;
  }

  private isAllowedPatentOrientationUrl(value: string): boolean {
    try {
      const url = new URL(value);
      return url.protocol === 'https:' && url.hostname.length > 0;
    } catch {
      return false;
    }
  }

  updatePatentOrientationShortDescription(event: Event): void {
    this.patentOrientationShortDescription.set((event.target as HTMLInputElement).value);
    this.patentOrientationMessage.set('');
    this.patentOrientationError.set('');
  }

  onPatentEditorReady(editor: { setData(data: string): void }): void {
    this.patentEditorInstance = editor;
    const html = this.patentOrientationHtml();
    if (html) {
      editor.setData(html);
    }
  }

  savePatentOrientationDraft(): void {
    if (this.savingPatentOrientation()) {
      return;
    }

    this.savingPatentOrientation.set(true);
    this.patentOrientationMessage.set('');
    this.patentOrientationError.set('');
    const normalizedHtml = this.normalizePatentOrientationHtml(this.patentOrientationHtml());
    this.patentOrientationHtml.set(normalizedHtml);
    this.adminProtectionGuideService.createDraft(
      this.userService.getAccessToken(),
      'INVENTION_PATENT',
      this.patentOrientationShortDescription(),
      normalizedHtml
    ).subscribe({
      next: draft => {
        this.latestPatentGuide.set(draft);
        this.patentOrientationShortDescription.set(draft.shortDescription);
        this.savedPatentOrientationShortDescription.set(draft.shortDescription);
        const normalizedDraftHtml = this.normalizePatentOrientationHtml(draft.nextStepsContentHtml);
        this.patentOrientationHtml.set(normalizedDraftHtml);
        this.savedPatentOrientationHtml.set(normalizedDraftHtml);
        this.patentEditorInstance?.setData(normalizedDraftHtml);
        this.savedPatentOrientationDraft.set(draft);
        this.savingPatentOrientation.set(false);
      },
      error: () => {
        this.patentOrientationError.set('No se pudo guardar el borrador de orientación. Inténtalo nuevamente.');
        this.savingPatentOrientation.set(false);
      }
    });
  }

  loadPatentOrientationGuide(): void {
    this.patentOrientationMessage.set('');
    this.utilityModelOrientationMessage.set('');
    this.additionalOrientationSections.forEach(section => {
      this.orientationState(section.type).message.set('');
    });

    this.adminProtectionGuideService.getAll(this.userService.getAccessToken()).subscribe({
      next: guides => {
        const latestPatentGuide = guides
          .filter(guide => guide.protectionType === 'INVENTION_PATENT')
          .sort((left, right) => right.version - left.version)[0] ?? null;
        this.latestPatentGuide.set(latestPatentGuide);
        this.savedPatentOrientationDraft.set(latestPatentGuide?.status === 'DRAFT' ? latestPatentGuide : null);
        this.patentOrientationShortDescription.set(latestPatentGuide?.shortDescription ?? '');
        this.savedPatentOrientationShortDescription.set(latestPatentGuide?.shortDescription ?? '');
        const html = this.normalizePatentOrientationHtml(latestPatentGuide?.nextStepsContentHtml ?? '');
        this.patentOrientationHtml.set(html);
        this.savedPatentOrientationHtml.set(html);
        this.patentEditorInstance?.setData(html);

        const latestUtilityModelGuide = guides
          .filter(guide => guide.protectionType === 'UTILITY_MODEL')
          .sort((left, right) => right.version - left.version)[0] ?? null;
        this.latestUtilityModelGuide.set(latestUtilityModelGuide);
        this.savedUtilityModelOrientationDraft.set(latestUtilityModelGuide?.status === 'DRAFT' ? latestUtilityModelGuide : null);
        this.utilityModelOrientationShortDescription.set(latestUtilityModelGuide?.shortDescription ?? '');
        this.savedUtilityModelOrientationShortDescription.set(latestUtilityModelGuide?.shortDescription ?? '');
        const utilityModelHtml = this.normalizePatentOrientationHtml(latestUtilityModelGuide?.nextStepsContentHtml ?? '');
        this.utilityModelOrientationHtml.set(utilityModelHtml);
        this.savedUtilityModelOrientationHtml.set(utilityModelHtml);
        this.utilityModelEditorInstance?.setData(utilityModelHtml);

        this.additionalOrientationSections.forEach(section => {
          const state = this.orientationState(section.type);
          const latestGuide = guides
            .filter(guide => guide.protectionType === section.type)
            .sort((left, right) => right.version - left.version)[0] ?? null;
          state.latestGuide.set(latestGuide);
          state.savedDraft.set(latestGuide?.status === 'DRAFT' ? latestGuide : null);
          state.shortDescription.set(latestGuide?.shortDescription ?? '');
          state.savedShortDescription.set(latestGuide?.shortDescription ?? '');
          const html = this.normalizePatentOrientationHtml(latestGuide?.nextStepsContentHtml ?? '');
          state.html.set(html);
          state.savedHtml.set(html);
          state.editorInstance?.setData(html);
        });
      },
      error: () => {
        this.patentOrientationError.set('No se pudo consultar el estado de la orientación.');
      }
    });
  }

  updateUtilityModelOrientationHtml(event: { editor: { getData(): string } }): void {
    this.utilityModelOrientationHtml.set(this.normalizePatentOrientationHtml(event.editor.getData()));
    this.utilityModelOrientationMessage.set('');
    this.utilityModelOrientationError.set('');
  }

  updateUtilityModelOrientationShortDescription(event: Event): void {
    this.utilityModelOrientationShortDescription.set((event.target as HTMLInputElement).value);
    this.utilityModelOrientationMessage.set('');
    this.utilityModelOrientationError.set('');
  }

  onUtilityModelEditorReady(editor: { setData(data: string): void }): void {
    this.utilityModelEditorInstance = editor;
    const html = this.utilityModelOrientationHtml();
    if (html) {
      editor.setData(html);
    }
  }

  saveUtilityModelOrientationDraft(): void {
    if (this.savingUtilityModelOrientation()) {
      return;
    }

    this.savingUtilityModelOrientation.set(true);
    this.utilityModelOrientationMessage.set('');
    this.utilityModelOrientationError.set('');
    const normalizedHtml = this.normalizePatentOrientationHtml(this.utilityModelOrientationHtml());
    this.utilityModelOrientationHtml.set(normalizedHtml);
    this.adminProtectionGuideService.createDraft(
      this.userService.getAccessToken(),
      'UTILITY_MODEL',
      this.utilityModelOrientationShortDescription(),
      normalizedHtml
    ).subscribe({
      next: draft => {
        this.latestUtilityModelGuide.set(draft);
        this.utilityModelOrientationShortDescription.set(draft.shortDescription);
        this.savedUtilityModelOrientationShortDescription.set(draft.shortDescription);
        const normalizedDraftHtml = this.normalizePatentOrientationHtml(draft.nextStepsContentHtml);
        this.utilityModelOrientationHtml.set(normalizedDraftHtml);
        this.savedUtilityModelOrientationHtml.set(normalizedDraftHtml);
        this.utilityModelEditorInstance?.setData(normalizedDraftHtml);
        this.savedUtilityModelOrientationDraft.set(draft);
        this.utilityModelOrientationMessage.set('Borrador de orientación guardado correctamente.');
        this.savingUtilityModelOrientation.set(false);
      },
      error: () => {
        this.utilityModelOrientationError.set('No se pudo guardar el borrador de orientación. Inténtalo nuevamente.');
        this.savingUtilityModelOrientation.set(false);
      }
    });
  }

  activateUtilityModelOrientationDraft(): void {
    const draft = this.savedUtilityModelOrientationDraft();
    if (draft) {
      const sanitizedHtml = this.normalizePatentOrientationHtml(draft.nextStepsContentHtml);
      const sanitizedDraft = { ...draft, nextStepsContentHtml: sanitizedHtml };
      this.savedUtilityModelOrientationDraft.set(sanitizedDraft);
      this.utilityModelOrientationHtml.set(sanitizedHtml);
      this.savedUtilityModelOrientationHtml.set(sanitizedHtml);
    }

    const guide = this.savedUtilityModelOrientationDraft();
    if (!this.showPublishUtilityModelOrientationModal() || !guide
      || this.hasUtilityModelOrientationChanges() || this.activatingUtilityModelOrientation()) {
      return;
    }

    this.activatingUtilityModelOrientation.set(true);
    this.utilityModelOrientationMessage.set('');
    this.utilityModelOrientationError.set('');
    this.adminProtectionGuideService.activate(this.userService.getAccessToken(), guide.guideId).subscribe({
      next: activeGuide => {
        this.showPublishUtilityModelOrientationModal.set(false);
        this.latestUtilityModelGuide.set(activeGuide);
        this.savedUtilityModelOrientationDraft.set(null);
        this.utilityModelOrientationMessage.set('Orientación publicada correctamente.');
        this.activatingUtilityModelOrientation.set(false);
        this.scheduleAdminSettingsReload();
      },
      error: () => {
        this.utilityModelOrientationError.set('No se pudo publicar la orientación. Inténtalo nuevamente.');
        this.activatingUtilityModelOrientation.set(false);
      }
    });
  }

  openPublishUtilityModelOrientationModal(): void {
    if (!this.savedUtilityModelOrientationDraft() || this.hasUtilityModelOrientationChanges()
      || this.savingUtilityModelOrientation() || this.activatingUtilityModelOrientation()) {
      return;
    }

    this.utilityModelOrientationError.set('');
    this.showPublishUtilityModelOrientationModal.set(true);
  }

  closePublishUtilityModelOrientationModal(): void {
    if (!this.activatingUtilityModelOrientation()) {
      this.showPublishUtilityModelOrientationModal.set(false);
    }
  }

  activatePatentOrientationDraft(): void {
    const draft = this.savedPatentOrientationDraft();
    if (draft) {
      const sanitizedHtml = this.normalizePatentOrientationHtml(draft.nextStepsContentHtml);
      const sanitizedDraft = { ...draft, nextStepsContentHtml: sanitizedHtml };
      this.savedPatentOrientationDraft.set(sanitizedDraft);
      this.patentOrientationHtml.set(sanitizedHtml);
      this.savedPatentOrientationHtml.set(sanitizedHtml);
    }

    const guide = this.savedPatentOrientationDraft();
    if (!this.showPublishPatentOrientationModal() || !guide
      || this.hasPatentOrientationChanges() || this.activatingPatentOrientation()) {
      return;
    }

    this.activatingPatentOrientation.set(true);
    this.patentOrientationMessage.set('');
    this.patentOrientationError.set('');
    this.adminProtectionGuideService.activate(this.userService.getAccessToken(), guide.guideId).subscribe({
      next: activeGuide => {
        this.showPublishPatentOrientationModal.set(false);
        this.latestPatentGuide.set(activeGuide);
        this.savedPatentOrientationDraft.set(null);
        this.showPatentOrientationMessage('Orientación publicada correctamente.');
        this.activatingPatentOrientation.set(false);
        this.scheduleAdminSettingsReload();
      },
      error: () => {
        this.patentOrientationError.set('No se pudo publicar la orientación. Inténtalo nuevamente.');
        this.activatingPatentOrientation.set(false);
      }
    });
  }

  openPublishPatentOrientationModal(): void {
    if (!this.savedPatentOrientationDraft() || this.hasPatentOrientationChanges()
      || this.savingPatentOrientation() || this.activatingPatentOrientation()) {
      return;
    }

    this.patentOrientationError.set('');
    this.showPublishPatentOrientationModal.set(true);
  }

  closePublishPatentOrientationModal(): void {
    if (!this.activatingPatentOrientation()) {
      this.showPublishPatentOrientationModal.set(false);
    }
  }

  private showPatentOrientationMessage(message: string): void {
    this.patentOrientationMessage.set(message);
  }

  saveDisclaimerDraft(): void {
    const latestDisclaimer = this.latestReportDisclaimer();
    if (!latestDisclaimer || !this.hasUnsavedDisclaimerChanges() || this.savingDisclaimerDraft()) {
      return;
    }

    this.savingDisclaimerDraft.set(true);
    this.disclaimerDraftMessage.set('');
    this.disclaimerDraftError.set('');
    this.adminReportDisclaimerService.createDraft(
      this.userService.getAccessToken(),
      this.disclaimerTitle(),
      this.disclaimerContent()
    ).subscribe({
      next: draft => {
        this.latestReportDisclaimer.set(draft);
        this.disclaimerTitle.set(draft.title);
        this.savedDisclaimerTitle.set(draft.title);
        this.disclaimerContent.set(draft.content);
        this.savedDisclaimerContent.set(draft.content);
        this.savedDisclaimerDraft.set(draft);
        this.disclaimerDraftMessage.set('Borrador guardado correctamente.');
        this.savingDisclaimerDraft.set(false);
      },
      error: () => {
        this.disclaimerDraftError.set('No se pudo guardar el borrador. Revisa el contenido e inténtalo nuevamente.');
        this.savingDisclaimerDraft.set(false);
      }
    });
  }

  publishDisclaimerDraft(): void {
    const draft = this.savedDisclaimerDraft();
    if (!this.showPublishDisclaimerModal() || !draft || this.hasUnsavedDisclaimerChanges()
      || this.savingDisclaimerDraft() || this.activatingDisclaimer()) {
      return;
    }

    this.activatingDisclaimer.set(true);
    this.disclaimerActivationMessage.set('');
    this.disclaimerActivationError.set('');
    this.adminReportDisclaimerService.activate(this.userService.getAccessToken(), draft.id).subscribe({
      next: activeDisclaimer => {
        this.showPublishDisclaimerModal.set(false);
        this.latestReportDisclaimer.set(activeDisclaimer);
        this.disclaimerTitle.set(activeDisclaimer.title);
        this.savedDisclaimerTitle.set(activeDisclaimer.title);
        this.disclaimerContent.set(activeDisclaimer.content);
        this.savedDisclaimerContent.set(activeDisclaimer.content);
        this.savedDisclaimerDraft.set(null);
        this.disclaimerDraftMessage.set('');
        this.disclaimerActivationMessage.set('Disclaimer publicado correctamente.');
        this.activatingDisclaimer.set(false);
        this.scheduleAdminSettingsReload();
      },
      error: () => {
        this.disclaimerActivationError.set('No se pudo publicar el borrador. Inténtalo nuevamente.');
        this.activatingDisclaimer.set(false);
      }
    });
  }

  openPublishDisclaimerModal(): void {
    if (!this.savedDisclaimerDraft() || this.hasUnsavedDisclaimerChanges()
      || this.savingDisclaimerDraft() || this.activatingDisclaimer()) {
      return;
    }

    this.disclaimerActivationError.set('');
    this.showPublishDisclaimerModal.set(true);
  }

  closePublishDisclaimerModal(): void {
    if (!this.activatingDisclaimer()) {
      this.showPublishDisclaimerModal.set(false);
    }
  }

  private consumeAdminSettingsReloadTarget(): 'predictions' | 'settings' {
    try {
      const storage = this.document.defaultView?.sessionStorage;
      const section = storage?.getItem(adminSettingsReloadKey);
      storage?.removeItem(adminSettingsReloadKey);
      return section === 'settings' ? 'settings' : 'predictions';
    } catch {
      return 'predictions';
    }
  }

  private scheduleAdminSettingsReload(): void {
    const browserWindow = this.document.defaultView;
    if (!browserWindow) {
      return;
    }

    browserWindow.setTimeout(() => {
      if (!this.adminAuthenticated()) {
        return;
      }

      try {
        browserWindow.sessionStorage.setItem(adminSettingsReloadKey, 'settings');
      } catch {
        return;
      }

      browserWindow.location.reload();
    }, 1000);
  }

  private loadAdminProfile(): void {
    const { doi, doiType } = this.accessForm.getRawValue();
    this.userService.findByDoi(doi).subscribe({
      next: admin => {
        if (admin.userType?.toUpperCase() !== 'ADMIN' || admin.doiType !== doiType) {
          return;
        }

        this.adminProfile.set(admin);
        if (this.adminSection() === 'profile') {
          this.loadProfileForm();
        }
      }
    });
  }

  loadAnalyses(): void {
    this.analysesLoading.set(true);
    this.analysesError.set('');
    this.adminAnalysisService.findAll(
      this.analysisPage(),
      this.analysisPageSize(),
      this.analysisSearch(),
      this.analysisFrom(),
      this.analysisTo(),
      this.userService.getAccessToken()
    ).subscribe({
      next: response => {
        this.analyses.set(response.content);
        this.analysisPage.set(response.page);
        this.analysisTotalPages.set(response.totalPages);
        this.analysisTotalElements.set(response.totalElements);
        this.analysesLoading.set(false);
      },
      error: () => {
        this.analysesError.set('No se pudo cargar el historial de predicciones.');
        this.analysesLoading.set(false);
      }
    });
  }

  changeAnalysisPage(page: number): void {
    if (this.analysesLoading() || page < 0 || page >= this.analysisTotalPages()) {
      return;
    }
    this.analysisPage.set(page);
    this.loadAnalyses();
  }

  changeAnalysisPageSize(event: Event): void {
    const size = Number((event.target as HTMLSelectElement).value);
    if (![5, 10, 20, 50, 100].includes(size)) {
      return;
    }
    this.analysisPageSize.set(size);
    this.analysisPage.set(0);
    this.loadAnalyses();
  }

  updateAnalysisSearch(event: Event): void {
    this.analysisSearch.set((event.target as HTMLInputElement).value);
  }

  updateAnalysisFrom(event: Event): void {
    this.analysisFrom.set((event.target as HTMLInputElement).value);
  }

  updateAnalysisTo(event: Event): void {
    this.analysisTo.set((event.target as HTMLInputElement).value);
  }

  searchAnalyses(): void {
    this.analysisPage.set(0);
    this.loadAnalyses();
  }

  downloadAnalysesCsv(): void {
    if (this.downloadingAnalyses()) {
      return;
    }

    this.downloadingAnalyses.set(true);
    this.analysesError.set('');
    this.adminAnalysisService.exportAll(
      this.analysisFrom(),
      this.analysisTo(),
      this.userService.getAccessToken()
    ).subscribe({
      next: response => {
        const blob = response.body;
        if (!blob) {
          this.analysesError.set('No se pudo descargar el CSV de análisis.');
          this.downloadingAnalyses.set(false);
          return;
        }

        const filename = response.headers.get('Content-Disposition')
          ?.match(/filename="?([^";]+)"?/i)?.[1]
          ?? `identipat-analisis-${new Date().toISOString().slice(0, 10)}.csv`;
        const url = URL.createObjectURL(blob);
        const link = this.document.createElement('a');
        link.href = url;
        link.download = filename;
        link.click();
        window.setTimeout(() => URL.revokeObjectURL(url));
        this.downloadingAnalyses.set(false);
      },
      error: () => {
        this.analysesError.set('No se pudo descargar el CSV de análisis.');
        this.downloadingAnalyses.set(false);
      }
    });
  }

  private createOrientationEditorState(): OrientationEditorState {
    const shortDescription = signal('');
    const savedShortDescription = signal('');
    const html = signal('');
    const savedHtml = signal('');
    return {
      shortDescription,
      savedShortDescription,
      shortDescriptionInvalid: computed(() => {
        const length = shortDescription().trim().length;
        return length > 0 && (length < 30 || length > 240);
      }),
      html,
      savedHtml,
      hasChanges: computed(() => shortDescription() !== savedShortDescription() || html() !== savedHtml()),
      canSave: computed(() => {
        const descriptionLength = shortDescription().trim().length;
        return descriptionLength >= 20 && descriptionLength <= 240 && html().trim().length > 0;
      }),
      saving: signal(false),
      message: signal(''),
      error: signal(''),
      latestGuide: signal<ProtectionGuide | null>(null),
      savedDraft: signal<ProtectionGuide | null>(null),
      activating: signal(false),
      showPublishModal: signal(false),
      editorInstance: null
    };
  }

  orientationState(type: AdditionalOrientationType): OrientationEditorState {
    return this.additionalOrientationStates.get(type)!;
  }

  updateAdditionalOrientationHtml(type: AdditionalOrientationType, event: { editor: { getData(): string } }): void {
    const state = this.orientationState(type);
    state.html.set(this.normalizePatentOrientationHtml(event.editor.getData()));
    state.message.set('');
    state.error.set('');
  }

  updateAdditionalOrientationShortDescription(type: AdditionalOrientationType, event: Event): void {
    const state = this.orientationState(type);
    state.shortDescription.set((event.target as HTMLInputElement).value);
    state.message.set('');
    state.error.set('');
  }

  onAdditionalOrientationEditorReady(type: AdditionalOrientationType, editor: { setData(data: string): void }): void {
    const state = this.orientationState(type);
    state.editorInstance = editor;
    const html = state.html();
    if (html) {
      editor.setData(html);
    }
  }

  saveAdditionalOrientationDraft(type: AdditionalOrientationType): void {
    const state = this.orientationState(type);
    if (state.saving()) {
      return;
    }

    state.saving.set(true);
    state.message.set('');
    state.error.set('');
    const normalizedHtml = this.normalizePatentOrientationHtml(state.html());
    state.html.set(normalizedHtml);
    this.adminProtectionGuideService.createDraft(
      this.userService.getAccessToken(),
      type,
      state.shortDescription(),
      normalizedHtml
    ).subscribe({
      next: draft => {
        state.latestGuide.set(draft);
        state.shortDescription.set(draft.shortDescription);
        state.savedShortDescription.set(draft.shortDescription);
        const normalizedDraftHtml = this.normalizePatentOrientationHtml(draft.nextStepsContentHtml);
        state.html.set(normalizedDraftHtml);
        state.savedHtml.set(normalizedDraftHtml);
        state.editorInstance?.setData(normalizedDraftHtml);
        state.savedDraft.set(draft);
        state.message.set('Borrador de orientación guardado correctamente.');
        state.saving.set(false);
      },
      error: () => {
        state.error.set('No se pudo guardar el borrador de orientación. Inténtalo nuevamente.');
        state.saving.set(false);
      }
    });
  }

  activateAdditionalOrientationDraft(type: AdditionalOrientationType): void {
    const state = this.orientationState(type);
    const draft = state.savedDraft();
    if (draft) {
      const sanitizedHtml = this.normalizePatentOrientationHtml(draft.nextStepsContentHtml);
      const sanitizedDraft = { ...draft, nextStepsContentHtml: sanitizedHtml };
      state.savedDraft.set(sanitizedDraft);
      state.html.set(sanitizedHtml);
      state.savedHtml.set(sanitizedHtml);
    }

    const guide = state.savedDraft();
    if (!state.showPublishModal() || !guide || state.hasChanges() || state.activating()) {
      return;
    }

    state.activating.set(true);
    state.message.set('');
    state.error.set('');
    this.adminProtectionGuideService.activate(this.userService.getAccessToken(), guide.guideId).subscribe({
      next: activeGuide => {
        state.showPublishModal.set(false);
        state.latestGuide.set(activeGuide);
        state.savedDraft.set(null);
        state.message.set('Orientación publicada correctamente.');
        state.activating.set(false);
        this.scheduleAdminSettingsReload();
      },
      error: () => {
        state.error.set('No se pudo publicar la orientación. Inténtalo nuevamente.');
        state.activating.set(false);
      }
    });
  }

  openPublishAdditionalOrientationModal(type: AdditionalOrientationType): void {
    const state = this.orientationState(type);
    if (!state.savedDraft() || state.hasChanges() || state.saving() || state.activating()) {
      return;
    }

    state.error.set('');
    state.showPublishModal.set(true);
  }

  closePublishAdditionalOrientationModal(type: AdditionalOrientationType): void {
    const state = this.orientationState(type);
    if (!state.activating()) {
      state.showPublishModal.set(false);
    }
  }

  downloadUsersCsv(): void {
    this.downloadingUsers.set(true);
    this.errorMessage.set('');
    this.userService.exportAll(this.userSearch(), this.userStatus(), this.userType()).subscribe({
      next: response => {
        const blob = response.body;
        if (!blob) {
          this.errorMessage.set('No se pudo descargar el archivo de usuarios.');
          this.downloadingUsers.set(false);
          return;
        }

        const contentDisposition = response.headers.get('Content-Disposition');
        const filename = contentDisposition?.match(/filename="?([^";]+)"?/i)?.[1]
          ?? `usuarios-${new Date().toISOString().slice(0, 10)}.csv`;
        const url = URL.createObjectURL(blob);
        const link = this.document.createElement('a');
        link.href = url;
        link.download = filename;
        link.click();
        window.setTimeout(() => URL.revokeObjectURL(url));
        this.downloadingUsers.set(false);
      },
      error: () => {
        this.errorMessage.set('No se pudieron exportar los usuarios.');
        this.downloadingUsers.set(false);
      }
    });
  }

  analysisStatusLabel(status: AnalysisStatus): string {
    const labels: Record<AnalysisStatus, string> = {
      RECEIVED: 'Recibida',
      PREPROCESSING: 'Procesando',
      ANALYZING: 'Analizando',
      COMPLETED: 'Completada',
      FAILED: 'Fallida'
    };
    return labels[status];
  }

  analysisSummary(summary: string | null): string {
    if (!summary) {
      return 'Aún no disponible.';
    }
    return summary.length > 150 ? `${summary.slice(0, 147)}...` : summary;
  }

  loadUsers(page = this.userPage()): void {
    this.loading.set(true);
    this.errorMessage.set('');

    this.userService.findAll(page, this.userPageSize(), this.userSearch(), this.userStatus(), this.userType()).subscribe({
      next: (response) => {
        this.users.set(response.content);
        this.userPage.set(response.page);
        this.userTotalPages.set(response.totalPages);
        this.userTotalElements.set(response.totalElements);
        this.loading.set(false);
      },
      error: () => {
        this.errorMessage.set('No se pudieron cargar los usuarios.');
        this.loading.set(false);
      }
    });
  }

  changeUserPage(page: number): void {
    if (this.loading() || page < 0 || page >= this.userTotalPages()) {
      return;
    }

    this.loadUsers(page);
  }

  changeUserPageSize(event: Event): void {
    const size = Number((event.target as HTMLSelectElement).value);
    if (![10, 20, 50, 100].includes(size)) {
      return;
    }

    this.userPageSize.set(size);
    this.loadUsers(0);
  }

  updateUserSearch(event: Event): void {
    this.userSearch.set((event.target as HTMLInputElement).value);
  }

  searchUsers(): void {
    this.loadUsers(0);
  }

  changeEditingUserType(event: Event): void {
    const userType = (event.target as HTMLSelectElement).value;
    if (!['STANDARD', 'ADMIN'].includes(userType)) {
      return;
    }

    const wasAdmin = this.editingUserType() === 'ADMIN';
    this.editingUserType.set(userType);
    const passwordControl = this.userForm.controls.password;
    if (userType === 'ADMIN') {
      const passwordRequired = this.editingOriginalUserType() !== 'ADMIN';
      if (!wasAdmin && passwordRequired) {
        passwordControl.setValue(this.defaultAdminPassword);
      }
      if (passwordRequired) {
        passwordControl.setValidators([Validators.required]);
      } else {
        passwordControl.clearValidators();
      }
    } else {
      passwordControl.setValue('');
      passwordControl.clearValidators();
    }
    passwordControl.updateValueAndValidity({ emitEvent: false });
    if (this.editingOriginalUserType() === 'ADMIN' && userType === 'ADMIN') {
      this.userForm.controls.doi.disable({ emitEvent: false });
      this.userForm.controls.doiType.disable({ emitEvent: false });
    } else {
      this.userForm.controls.doi.enable({ emitEvent: false });
      this.userForm.controls.doiType.enable({ emitEvent: false });
    }
  }

  toggleAdminPasswordVisibility(): void {
    this.showAdminPassword.update(visible => !visible);
  }

  changeUserStatus(event: Event): void {
    const status = (event.target as HTMLSelectElement).value;
    if (!['', 'A', 'I'].includes(status)) {
      return;
    }

    this.userStatus.set(status);
    this.loadUsers(0);
  }

  changeUserType(event: Event): void {
    const userType = (event.target as HTMLSelectElement).value;
    if (!['', 'STANDARD', 'ADMIN'].includes(userType)) {
      return;
    }

    this.userType.set(userType);
    this.loadUsers(0);
  }

  registerStandard(): void {
    if (this.saving()) {
      return;
    }
    if (this.userForm.invalid || !this.legalDocument() || this.legalLoading()) {
      this.userForm.markAllAsTouched();
      this.accessMessage.set(this.legalDocument()
        ? 'Completa correctamente todos los campos obligatorios.'
        : 'El documento legal debe estar disponible antes de completar el registro.');
      return;
    }

    this.saving.set(true);
    this.registrationModal.set('registering');
    this.accessMessage.set('');
    this.userService.create(this.registrationPayload()).subscribe({
      next: () => {
        const { doi, doiType } = this.userForm.getRawValue();
        this.accessForm.setValue({ doi, doiType });
        this.createStandardSession(doi, doiType, true);
      },
      error: error => {
        this.saving.set(false);
        this.registrationModal.set(null);
        if (this.apiErrorCode(error) === 'LEGAL_DOCUMENT_CHANGED') {
          this.loadLegalDocumentForRegistration('Los términos fueron actualizados mientras completabas el registro. Revísalos nuevamente para continuar.');
          return;
        }
        if (this.apiErrorCode(error) === 'LEGAL_DOCUMENT_NOT_FOUND') {
          this.legalDocument.set(null);
          this.legalError.set('Los Términos de uso y la Política de Privacidad aún no están disponibles. Inténtalo nuevamente más tarde.');
          this.userForm.controls.termsAccepted.setValue(false);
          this.userForm.controls.termsAccepted.disable({ emitEvent: false });
          return;
        }
        this.accessMessage.set('No se pudo completar el registro. Verifica los datos e inténtalo nuevamente.');
      }
    });
  }

  submitAnalysis(): void {
    if (this.submittingAnalysis()) {
      return;
    }
    if (!this.adminAuthenticated() && this.standardAccessState() !== 'READY') {
      this.analysisMessage.set('Debes aceptar el documento legal vigente antes de iniciar un análisis.');
      return;
    }
    if (!this.adminAuthenticated() && this.standardPredictionCount() >= standardPredictionLimit) {
      this.predictionLimitModal.set(true);
      return;
    }
    const selectedPdf = this.selectedPdf();
    const selectedAudio = this.selectedAudio();
    const selectedImage = this.selectedImage();
    const pdfLimits = this.pdfAnalysisLimits();
    if (selectedPdf && !pdfLimits) {
      this.loadPdfAnalysisLimits();
      return;
    }
    if (selectedPdf && pdfLimits && selectedPdf.size > pdfLimits.maxFileSizeBytes) {
      this.showPdfError(this.pdfTooLargeMessage());
      return;
    }
    if (selectedImage) {
      const description = this.analysisForm.controls.description.value.trim();
      if (description.split(/\s+/).filter(Boolean).length < 20) {
        this.analysisMessage.set('Cuando adjuntas una imagen, la descripción debe tener al menos 20 palabras.');
        return;
      }
    } else if (!selectedPdf && !selectedAudio && this.analysisForm.invalid) {
      this.analysisForm.markAllAsTouched();
      return;
    }

    this.submittingAnalysis.set(true);
    this.analysisMessage.set('');
    this.analysisResult.set(null);
    this.diagnosticReport.set(null);
    this.analysisGuidance.set(null);
    this.reportLoadError.set('');

    if (this.useExampleAnalysis) {
      this.loadExampleAnalysis(selectedImage ? 'IMAGE' : selectedPdf ? 'PDF' : selectedAudio ? 'AUDIO' : 'TEXT');
      return;
    }

    const { description } = this.analysisForm.getRawValue();
    const adminAccessToken = this.adminAuthenticated() ? this.userService.getAccessToken() : '';
    let intent: PendingAnalysisIntent;
    try {
      intent = this.resolveAnalysisIntent(description, selectedPdf, selectedAudio, selectedImage);
    } catch {
      this.submittingAnalysis.set(false);
      this.analysisMessage.set('Tu navegador no pudo generar una clave segura. Actualízalo e inténtalo nuevamente.');
      return;
    }

    if (intent.analysisId) {
      this.pendingAnalysisId.set(intent.analysisId);
      this.pollAnalysis(intent.analysisId, adminAccessToken);
      return;
    }

    const request = selectedImage
      ? this.standardAnalysisService.createImageAnalysis(selectedImage, description, intent.key, adminAccessToken)
      : selectedPdf
      ? this.standardAnalysisService.createPdfAnalysis(selectedPdf, intent.key, adminAccessToken)
      : selectedAudio
        ? this.standardAnalysisService.createAudioAnalysis(selectedAudio, intent.key, adminAccessToken)
        : this.standardAnalysisService.createTextAnalysis(description, intent.key, adminAccessToken);
    request.subscribe({
      next: ({ analysisId }) => {
        intent.analysisId = analysisId;
        this.pendingAnalysisId.set(analysisId);
        this.refreshPendingAnalysisResumeState();
        this.analysisMessage.set('');
        this.pollAnalysis(analysisId, adminAccessToken);
      },
      error: error => {
        this.submittingAnalysis.set(false);
        const code = this.apiErrorCode(error);
        if (!this.adminAuthenticated() && code === 'CONSENT_REQUIRED') {
          this.analysisMessage.set('');
          this.loadConsentDocument('Los términos vigentes cambiaron. Revísalos antes de volver a enviar tu análisis.');
          return;
        }
        if (!this.adminAuthenticated() && code === 'STANDARD_SESSION_REQUIRED') {
          this.handleExpiredStandardSession();
          return;
        }
        this.handleAnalysisSubmissionError(error, code);
      }
    });
  }

  private resolveAnalysisIntent(
    description: string,
    pdf: File | null,
    audio: File | null,
    image: File | null
  ): PendingAnalysisIntent {
    const type: AnalysisIntentType = image ? 'IMAGE' : pdf ? 'PDF' : audio ? 'AUDIO' : 'TEXT';
    const file = image ?? pdf ?? audio;
    const current = this.pendingAnalysisIntent;
    const unchanged = current?.type === type
      && (type === 'TEXT' ? current.description === description
        : type === 'IMAGE' ? current.file === file && current.description === description
        : current.file === file);
    if (unchanged && current) {
      return current;
    }

    const intent: PendingAnalysisIntent = {
      type,
      key: this.createIdempotencyKey(),
      description: type === 'TEXT' || type === 'IMAGE' ? description : null,
      file,
      analysisId: null
    };
    this.pendingAnalysisIntent = intent;
    this.pendingAnalysisId.set(null);
    this.refreshPendingAnalysisResumeState();
    return intent;
  }

  private createIdempotencyKey(): string {
    const secureCrypto = globalThis.crypto;
    if (!secureCrypto?.getRandomValues) {
      throw new Error('Secure random UUID generation is unavailable');
    }
    if (typeof secureCrypto.randomUUID === 'function') {
      return secureCrypto.randomUUID();
    }

    const bytes = secureCrypto.getRandomValues(new Uint8Array(16));
    bytes[6] = (bytes[6] & 0x0f) | 0x40;
    bytes[8] = (bytes[8] & 0x3f) | 0x80;
    const hex = Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('');
    return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
  }

  private handleAnalysisSubmissionError(error: unknown, code: string | null): void {
    const retry = this.retryAfterLabel(error);
    if (error instanceof HttpErrorResponse && error.status === 413) {
      this.showPdfError(
        code === 'AUDIO_TOO_LARGE'
          ? 'El archivo de audio supera el límite de tamaño configurado.'
          : this.pdfTooLargeMessage()
      );
      return;
    }
    switch (code) {
      case 'PDF_TOO_LARGE':
        this.showPdfError(this.pdfTooLargeMessage());
        return;
      case 'PDF_PAGE_LIMIT_EXCEEDED': {
        const maxPages = this.pdfAnalysisLimits()?.maxPages;
        this.showPdfError(maxPages
          ? `El PDF supera el máximo configurado de ${maxPages} páginas.`
          : 'El PDF supera el máximo de páginas configurado.');
        return;
      }
      case 'PDF_ENCRYPTED':
      case 'PDF_ENCRYPTED_NOT_SUPPORTED':
        this.showPdfError('El PDF está cifrado o protegido por contraseña. Quita la protección y vuelve a adjuntarlo.');
        return;
      case 'INVALID_PDF':
        this.showPdfError('El archivo no es un PDF válido o está dañado.');
        return;
      case 'UNSUPPORTED_PDF_MEDIA_TYPE':
        this.showPdfError('El archivo seleccionado no tiene un formato PDF compatible.');
        return;
      case 'PREPROCESSING_SERVICE_UNAVAILABLE':
        this.showPdfError('El servicio de procesamiento de PDF no está disponible temporalmente. Inténtalo nuevamente.');
        return;
      case 'IDEMPOTENCY_REQUEST_IN_PROGRESS':
        this.analysisMessage.set(
          `Tu solicitud todavía se está recibiendo; reintenta${retry || ' en unos segundos'}.`
        );
        return;
      case 'IDEMPOTENCY_KEY_CONFLICT':
        this.clearPendingAnalysisIntent();
        this.analysisMessage.set(
          'La solicitud cambió y no puede reutilizar la clave anterior. Vuelve a enviarla para iniciar una nueva.'
        );
        return;
      case 'ANALYSIS_QUOTA_EXCEEDED':
        this.analysisMessage.set(`Alcanzaste el límite de consultas. Podrás intentar nuevamente${retry}.`);
        return;
      case 'ANALYSIS_ALREADY_ACTIVE':
        this.analysisMessage.set('Ya tienes un análisis en curso. Espera a que termine.');
        return;
      case 'AUDIO_PREPROCESSING_BUSY':
        this.analysisMessage.set(`El servicio de audio está ocupado. Inténtalo más tarde${retry}.`);
        return;
      case 'ANALYSIS_CAPACITY_EXCEEDED':
        this.analysisMessage.set(`El servicio está ocupado. Inténtalo más tarde${retry}.`);
        return;
      default:
        if (error instanceof HttpErrorResponse && error.status === 0) {
          this.analysisMessage.set(
            'No pudimos confirmar si la solicitud fue recibida. Reintenta sin cambiar el contenido para recuperarla de forma segura.'
          );
          return;
        }
        this.analysisMessage.set('Por el momento no podemos atenderlo, por favor intente en unos minutos');
        this.cancelAnalysisFailureLogout();
        this.analysisFailureLogoutTimer = window.setTimeout(() => {
          this.analysisFailureLogoutTimer = null;
          this.analysisMessage.set('');
          this.closeSessionAndReturnHomeAfterAnalysisFailure();
        }, 3000);
    }
  }

  private cancelAnalysisFailureLogout(): void {
    if (this.analysisFailureLogoutTimer !== null) {
      window.clearTimeout(this.analysisFailureLogoutTimer);
      this.analysisFailureLogoutTimer = null;
    }
  }

  private closeSessionAndReturnHomeAfterAnalysisFailure(): void {
    if (this.adminAuthenticated()) {
      this.accessForm.reset({ doiType: 'DNI', doi: '' });
      this.logout();
      return;
    }

    this.navigationPending.set('exit');
    this.standardSessionService.closeSession().subscribe({
      next: () => this.finishStandardLogoutAfterAnalysisFailure(),
      error: () => this.finishStandardLogoutAfterAnalysisFailure()
    });
  }

  private finishStandardLogoutAfterAnalysisFailure(): void {
    this.navigationPending.set(null);
    this.exitSession();
  }

  private retryAfterLabel(error: unknown): string {
    if (!(error instanceof HttpErrorResponse)) {
      return '';
    }
    const raw = error.headers.get('Retry-After');
    if (raw === null || !/^\d+$/.test(raw)) {
      return '';
    }
    const seconds = Number(raw);
    if (!Number.isSafeInteger(seconds) || seconds <= 0) {
      return '';
    }
    if (seconds < 60) {
      return ` en ${seconds} segundo${seconds === 1 ? '' : 's'}`;
    }
    const minutes = Math.ceil(seconds / 60);
    return ` en aproximadamente ${minutes} minuto${minutes === 1 ? '' : 's'}`;
  }

  private clearPendingAnalysisIntent(): void {
    this.pendingAnalysisIntent = null;
    this.pendingAnalysisId.set(null);
    this.canResumePendingAnalysis.set(false);
  }

  private refreshPendingAnalysisResumeState(): void {
    const intent = this.pendingAnalysisIntent;
    if (!intent?.analysisId || this.pendingAnalysisId() !== intent.analysisId) {
      this.canResumePendingAnalysis.set(false);
      return;
    }

    const pdf = this.selectedPdf();
    const audio = this.selectedAudio();
    const image = this.selectedImage();
    const currentType: AnalysisIntentType = image ? 'IMAGE' : pdf ? 'PDF' : audio ? 'AUDIO' : 'TEXT';
    const currentFile = image ?? pdf ?? audio;
    const { description } = this.analysisForm.getRawValue();
    this.canResumePendingAnalysis.set(
      intent.type === currentType
      && (currentType === 'TEXT' || currentType === 'IMAGE'
        ? intent.description === description && intent.file === currentFile
        : intent.file === currentFile)
    );
  }

  private loadExampleAnalysis(inputType: string): void {
    const analysisId = 'example-analysis';
    forkJoin({
      report: this.standardAnalysisService.getExampleDiagnosticReport(),
      guidance: this.standardAnalysisService.getExampleGuidance()
    }).subscribe({
      next: ({ report, guidance }) => {
        const now = new Date().toISOString();
        this.analysisResult.set({
          analysisId,
          inputType,
          status: 'COMPLETED',
          createdAt: now,
          startedAt: now,
          completedAt: now,
          failedAt: null,
          result: null,
          failure: null
        });
        this.diagnosticReport.set({ ...report, analysisId, inputType, analysisCompletedAt: now });
        this.analysisGuidance.set({ ...guidance, analysisId });
        this.submittingAnalysis.set(false);
        this.analysisMessage.set('');
        this.view.set('standard-result');
        this.countStandardPrediction(analysisId, `example-analysis-${++this.exampleAnalysisSequence}`);
        this.scrollToTop();
      },
      error: () => {
        this.submittingAnalysis.set(false);
        this.analysisMessage.set('No se pudo cargar el reporte de ejemplo.');
      }
    });
  }

  onPdfSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';

    this.selectPdf(file);
  }

  onPdfDropped(file: File): void {
    this.selectPdf(file);
  }

  onImageSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    input.value = '';
    this.selectImage(file);
  }

  onImageDropped(file: File): void {
    this.selectImage(file);
  }

  private selectImage(file: File | undefined): void {
    if (!file) return;
    this.imageErrorMessage.set('');
    if (!['image/jpeg', 'image/png'].includes(file.type)) {
      this.imageErrorMessage.set('Solo se permiten imágenes JPG, JPEG o PNG.');
      return;
    }
    if (file.size > 5 * 1024 * 1024) {
      this.imageErrorMessage.set('La imagen supera el límite permitido de 5 MiB.');
      return;
    }
    this.selectedImage.set(file);
    this.selectedPdf.set(null);
    this.selectedAudio.set(null);
    this.analysisForm.controls.description.setValue('');
    this.analysisForm.controls.description.markAsUntouched();
    this.analysisMessage.set('');
    this.clearPendingAnalysisIntent();
  }

  removeSelectedImage(): void {
    this.selectedImage.set(null);
    this.imageErrorMessage.set('');
    this.analysisForm.controls.description.markAsTouched();
    this.clearPendingAnalysisIntent();
  }

  private selectPdf(file: File | undefined): void {
    if (!file) {
      return;
    }

    this.pdfErrorMessage.set('');
    this.pdfLimitsError.set('');
    this.selectedPdf.set(file);
    this.selectedAudio.set(null);
    this.selectedImage.set(null);
    this.imageErrorMessage.set('');
    this.analysisForm.controls.description.setValue('');
    this.analysisForm.controls.description.markAsUntouched();
    this.analysisMessage.set('');
    this.clearPendingAnalysisIntent();
    this.loadPdfAnalysisLimits();
  }

  removeSelectedPdf(): void {
    this.selectedPdf.set(null);
    this.pdfLimitsError.set('');
    this.selectedImage.set(null);
    this.analysisForm.controls.description.setValue('');
    this.analysisForm.controls.description.markAsUntouched();
    this.analysisMessage.set('');
    this.clearPendingAnalysisIntent();
  }

  dismissPdfTooLarge(): void {
    this.pdfErrorMessage.set('');
    this.removeSelectedPdf();
  }

  retryPdfAnalysisLimits(): void {
    this.loadPdfAnalysisLimits();
  }

  private loadPdfAnalysisLimits(): void {
    if (this.pdfAnalysisLimits() || this.pdfLimitsLoading()) {
      return;
    }

    this.pdfLimitsLoading.set(true);
    this.standardAnalysisService.getPdfAnalysisLimits().subscribe({
      next: limits => {
        this.pdfLimitsLoading.set(false);
        const values = [
          limits.maxFileSizeBytes,
          limits.maxPages,
          limits.standardMaxPerHour,
          limits.standardMaxPer24Hours,
          limits.standardAudioMaxPer24Hours,
          limits.standardMaxActive,
          limits.globalMaxActive,
          limits.audioMaxPreprocessing
        ];
        if (values.some(value => !Number.isSafeInteger(value) || value < 1)) {
          this.pdfLimitsError.set('No se pudieron cargar límites válidos para procesar el PDF. Inténtalo nuevamente.');
          return;
        }
        this.pdfAnalysisLimits.set(limits);
        this.pdfLimitsError.set('');
      },
      error: () => {
        this.pdfLimitsLoading.set(false);
        this.pdfLimitsError.set('No se pudieron cargar los límites actuales de análisis. Reintenta.');
      }
    });
  }

  private pdfTooLargeMessage(): string {
    const bytes = this.pdfAnalysisLimits()?.maxFileSizeBytes;
    if (!bytes) {
      return 'El archivo PDF supera el límite configurado.';
    }
    const bytesPerMebibyte = 1024 * 1024;
    const limitLabel = bytes % bytesPerMebibyte === 0
      ? `${bytes / bytesPerMebibyte} MiB`
      : `${new Intl.NumberFormat('es-PE').format(bytes)} bytes`;
    return `El archivo PDF supera el límite configurado (${limitLabel}).`;
  }

  async toggleAudioRecording(): Promise<void> {
    if (this.recordingAudio()) {
      this.stopAudioRecording();
      return;
    }

    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === 'undefined') {
      this.analysisMessage.set('Tu navegador no permite grabar audio.');
      return;
    }

    try {
      this.recordingStream = await navigator.mediaDevices.getUserMedia({ audio: true });
      const mimeType = ['audio/webm;codecs=opus', 'audio/webm', 'audio/mp4']
        .find(type => MediaRecorder.isTypeSupported(type)) ?? '';
      this.mediaRecorder = new MediaRecorder(this.recordingStream, mimeType ? { mimeType } : undefined);
      this.recordingChunks = [];
      this.mediaRecorder.ondataavailable = event => {
        if (event.data.size > 0) this.recordingChunks.push(event.data);
      };
      this.mediaRecorder.onstop = () => {
        const type = this.mediaRecorder?.mimeType || 'audio/webm';
        const extension = type.includes('mp4') ? 'm4a' : 'webm';
        const blob = new Blob(this.recordingChunks, { type });
        this.selectedAudio.set(new File([blob], `grabacion-${Date.now()}.${extension}`, { type }));
        this.selectedPdf.set(null);
        this.selectedImage.set(null);
        this.imageErrorMessage.set('');
        this.analysisForm.controls.description.setValue('');
        this.analysisForm.controls.description.markAsUntouched();
        this.recordingAudio.set(false);
        this.stopRecordingTimer();
        this.stopRecordingLimitTimer();
        this.recordingStream?.getTracks().forEach(track => track.stop());
        this.recordingStream = null;
        this.analysisMessage.set('');
        this.clearPendingAnalysisIntent();
      };
      this.mediaRecorder.start();
      this.recordingStartedAt = Date.now();
      this.recordingMilliseconds.set(0);
      this.recordingTimer = window.setInterval(() => {
        const elapsed = Date.now() - this.recordingStartedAt;
        this.recordingMilliseconds.set(Math.min(elapsed, AUDIO_RECORDING_LIMIT_MS));
      }, 50);
      this.recordingLimitTimer = window.setTimeout(() => {
        this.recordingMilliseconds.set(AUDIO_RECORDING_LIMIT_MS);
        this.stopRecordingTimer();
        this.stopAudioRecording();
      }, AUDIO_RECORDING_LIMIT_MS);
      this.recordingAudio.set(true);
      this.analysisMessage.set('Grabando... pulsa el botón para detener.');
    } catch {
      this.recordingAudio.set(false);
      this.stopRecordingTimer();
      this.stopRecordingLimitTimer();
      this.recordingStream?.getTracks().forEach(track => track.stop());
      this.recordingStream = null;
      this.analysisMessage.set('No se pudo acceder al micrófono. Revisa los permisos del navegador.');
    }
  }

  stopAudioRecording(): void {
    if (this.recordingAudio() && this.mediaRecorder?.state !== 'inactive') {
      this.mediaRecorder?.stop();
    }
  }

  recordingTimeLabel(): string {
    const milliseconds = this.recordingMilliseconds();
    const minutes = Math.floor(milliseconds / 60000).toString().padStart(2, '0');
    const seconds = Math.floor((milliseconds % 60000) / 1000).toString().padStart(2, '0');
    const remainder = Math.floor((milliseconds % 1000) / 10).toString().padStart(2, '0');
    return `${minutes}:${seconds}:${remainder}`;
  }

  private stopRecordingTimer(): void {
    if (this.recordingTimer !== null) {
      window.clearInterval(this.recordingTimer);
      this.recordingTimer = null;
    }
  }

  private stopRecordingLimitTimer(): void {
    if (this.recordingLimitTimer !== null) {
      window.clearTimeout(this.recordingLimitTimer);
      this.recordingLimitTimer = null;
    }
  }

  removeSelectedAudio(): void {
    this.selectedAudio.set(null);
    this.selectedImage.set(null);
    this.analysisForm.controls.description.setValue('');
    this.analysisForm.controls.description.markAsUntouched();
    this.analysisMessage.set('');
    this.clearPendingAnalysisIntent();
  }

  async downloadReportPdf(_content: HTMLElement): Promise<void> {
    const analysis = this.analysisResult();
    const analysisId = analysis?.analysisId;
    if (!analysisId || analysis.status !== 'COMPLETED' || !this.diagnosticReport() || this.downloadingReportPdf()) {
      return;
    }

    this.downloadingReportPdf.set(true);
    this.reportPdfError.set('');
    try {
      window.print();
    } catch {
      if (this.analysisResult()?.analysisId === analysisId) {
        this.reportPdfError.set('No se pudo abrir la ventana de impresión. Inténtalo nuevamente.');
      }
    } finally {
      this.downloadingReportPdf.set(false);
    }
  }

  private pollAnalysis(analysisId: string, accessToken = ''): void {
    this.standardAnalysisService.getAnalysis(analysisId, accessToken).subscribe({
      next: (analysis) => {
        this.analysisResult.set(analysis);
        if (analysis.status === 'COMPLETED' || analysis.status === 'FAILED') {
          this.selectedPdf.set(null);
          this.selectedAudio.set(null);
          this.selectedImage.set(null);
          this.clearPendingAnalysisIntent();
          if (analysis.status === 'FAILED') {
            this.submittingAnalysis.set(false);
            this.analysisMessage.set('El análisis no pudo completarse.');
            this.view.set('standard-result');
            this.scrollToTop();
            return;
          }

          this.loadDiagnosticReport(analysisId, accessToken);
          return;
        }

        window.setTimeout(() => this.pollAnalysis(analysisId, accessToken), 2000);
      },
      error: error => {
        this.submittingAnalysis.set(false);
        if (!this.adminAuthenticated() && this.apiErrorCode(error) === 'STANDARD_SESSION_REQUIRED') {
          this.handleExpiredStandardSession();
          return;
        }
        this.analysisMessage.set(
          'No se pudo consultar el resultado. Reanuda el seguimiento sin crear otro análisis.'
        );
      }
    });
  }

  private loadDiagnosticReport(analysisId: string, accessToken: string): void {
    this.standardAnalysisService.getReport(analysisId, accessToken).subscribe({
      next: report => {
        this.diagnosticReport.set(report);
        this.standardAnalysisService.getGuidance(analysisId, accessToken).subscribe({
          next: guidance => this.analysisGuidance.set(guidance),
          error: error => {
            if (!this.adminAuthenticated() && this.apiErrorCode(error) === 'STANDARD_SESSION_REQUIRED') {
              this.handleExpiredStandardSession();
              return;
            }
            this.analysisGuidance.set(null);
          }
        });
        this.submittingAnalysis.set(false);
        this.analysisMessage.set('');
        this.reportLoadError.set('');
        this.view.set('standard-result');
        this.countStandardPrediction(analysisId);
        this.scrollToTop();
      },
      error: error => {
        this.submittingAnalysis.set(false);
        if (!this.adminAuthenticated() && this.apiErrorCode(error) === 'STANDARD_SESSION_REQUIRED') {
          this.handleExpiredStandardSession();
          return;
        }
        this.reportLoadError.set('No se pudo cargar el reporte diagnóstico. Inténtalo nuevamente.');
        this.analysisMessage.set('No se pudo cargar el reporte diagnóstico.');
      }
    });
  }

  protectionTypeLabel(type: string | null | undefined): string {
    const labels: Record<string, string> = {
      INVENTION_PATENT: 'Patente de invención',
      UTILITY_MODEL: 'Modelo de utilidad',
      INDUSTRIAL_DESIGN: 'Diseño industrial',
      DISTINCTIVE_SIGN: 'Signo distintivo',
      COPYRIGHT: 'Derechos de autor',
      PLANT_BREEDER_CERTIFICATE: 'Certificado de Obtentor',
      TRADE_SECRET: 'Secreto empresarial',
      OTHER: 'Otra modalidad'
    };
    return type ? labels[type] ?? type : 'campo faltante';
  }

  reportInputTypeLabel(type: string | null | undefined): string {
    const labels: Record<string, string> = {
      TEXT: 'Texto',
      PDF: 'PDF',
      AUDIO: 'Audio'
    };
    return type ? labels[type] ?? type : 'campo faltante';
  }

  openNextStepsModal(
    modality: string,
    protectionType: string | null | undefined,
    guidance: AnalysisGuidanceResponse['modalities'][number] | null
  ): void {
    const contentHtml = guidance?.nextSteps?.contentHtml;
    this.nextStepsModal.set({ modality, contentHtml: contentHtml?.trim() || null });

    const analysisId = this.analysisResult()?.analysisId;
    if (!analysisId || !protectionType || !guidance?.guideVersion || !guidance.nextSteps || this.adminAuthenticated()) {
      return;
    }

    this.standardAnalysisService.recordGuidanceView(analysisId, protectionType, guidance.guideVersion).subscribe({
      error: error => {
        if (!this.adminAuthenticated() && this.apiErrorCode(error) === 'STANDARD_SESSION_REQUIRED') {
          this.handleExpiredStandardSession();
        }
      }
    });
  }

  closeNextStepsModal(): void {
    this.nextStepsModal.set(null);
  }

  handleOpenNextSteps(request: OpenNextStepsRequest): void {
    this.openNextStepsModal(request.modality, request.protectionType, request.guidance);
  }

  submit(): void {
    const userId = this.editingUserId();
    if (userId === null) {
      return;
    }

    if (this.userForm.invalid) {
      this.userForm.markAllAsTouched();
      this.errorMessage.set('Completa correctamente todos los campos obligatorios.');
      return;
    }

    const formValue = this.userForm.getRawValue();
    const userData = { ...this.personalDataPayload(), userType: this.editingUserType() };

    this.saving.set(true);
    this.errorMessage.set('');

    const request$: Observable<unknown> = this.editingOriginalUserType() === 'ADMIN'
      && this.editingUserType() === 'ADMIN'
      ? this.userService.updateProfile(userId, userData)
      : this.userService.update(userId, {
        ...userData,
        password: formValue.password || undefined
      });

    request$.subscribe({
      next: () => {
        this.saving.set(false);
        this.cancelEdit();
        this.loadUsers();
      },
      error: () => {
        this.errorMessage.set('No se pudo guardar el usuario.');
        this.saving.set(false);
      }
    });
  }

  toggleEditingUserStatus(): void {
    const userId = this.editingUserId();
    if (userId === null) {
      return;
    }

    const activating = this.editingUserStatus().toUpperCase() === 'I';
    const action = activating ? 'activar' : 'inactivar';
    const accepted = confirm(`¿Seguro que quieres ${action} al usuario #${userId}?`);
    if (!accepted) {
      return;
    }

    this.saving.set(true);
    this.editErrorMessage.set('');
    const user = this.users().find(candidate => candidate.userId === userId);
    if (!user) {
      this.saving.set(false);
      this.editErrorMessage.set('No se pudo encontrar el usuario para actualizar su estado.');
      return;
    }

    this.userService.update(userId, { ...user, status: activating ? 'A' : 'I' }).subscribe({
      next: () => {
        this.saving.set(false);
        this.editingUserStatus.set(activating ? 'A' : 'I');
        this.loadUsers();
      },
      error: () => {
        this.saving.set(false);
        this.editErrorMessage.set(`No se pudo ${action} el usuario.`);
      }
    });
  }

  startEdit(user: User): void {
    if (!user.userId) {
      return;
    }

    this.editingUserId.set(user.userId);
    this.editingUserStatus.set(user.status?.toUpperCase() === 'I' ? 'I' : 'A');
    this.editErrorMessage.set('');
    this.editingUserType.set(user.userType);
    this.editingOriginalUserType.set(user.userType);
    this.showAdminPassword.set(false);
    const passwordControl = this.userForm.controls.password;
    passwordControl.clearValidators();
    passwordControl.updateValueAndValidity({ emitEvent: false });
    if (user.userType === 'ADMIN') {
      this.userForm.controls.doi.disable({ emitEvent: false });
      this.userForm.controls.doiType.disable({ emitEvent: false });
    } else {
      this.userForm.controls.doi.enable({ emitEvent: false });
      this.userForm.controls.doiType.enable({ emitEvent: false });
    }
    this.userForm.setValue({
      firstName: user.firstName,
      paternalLastName: user.paternalLastName,
      maternalLastName: user.maternalLastName,
      doi: user.doi,
      doiType: user.doiType,
      birthDate: this.toDateInputValue(user.birthDate),
      gender: user.gender,
      email: user.email,
      mobilePhone: user.mobilePhone,
      profession: user.profession,
      password: '',
      termsAccepted: true
    });
    this.showEditModal.set(true);
  }

  cancelEdit(): void {
    this.editingUserId.set(null);
    this.editingUserStatus.set('A');
    this.editErrorMessage.set('');
    this.editingUserType.set('STANDARD');
    this.editingOriginalUserType.set('STANDARD');
    this.showAdminPassword.set(false);
    this.showEditModal.set(false);
    this.userForm.controls.doi.enable({ emitEvent: false });
    this.userForm.controls.doiType.enable({ emitEvent: false });
    this.userForm.controls.password.clearValidators();
    this.userForm.controls.password.updateValueAndValidity({ emitEvent: false });
    this.userForm.reset({
      firstName: '',
      paternalLastName: '',
      maternalLastName: '',
      doi: '',
      doiType: '',
      birthDate: '',
      gender: '',
      email: '',
      mobilePhone: '',
      profession: '',
      password: '',
      termsAccepted: false
    });
  }

  toggleStatus(user: User): void {
    if (!user.userId) {
      return;
    }

    const activating = user.status?.toUpperCase() === 'I';
    const action = activating ? 'activar' : 'inactivar';
    const accepted = confirm(`¿Seguro que quieres ${action} al usuario #${user.userId}?`);
    if (!accepted) {
      return;
    }

    this.errorMessage.set('');
    this.userService.update(user.userId, { ...user, status: activating ? 'A' : 'I' }).subscribe({
      next: () => this.loadUsers(),
      error: () => this.errorMessage.set(`No se pudo ${action} el usuario.`)
    });
  }

  isStandard(user: User): boolean {
    return user.userType?.toUpperCase() === 'STANDARD';
  }

  isInactive(user: User): boolean {
    return user.status?.toUpperCase() === 'I';
  }

  isEditing(user: User): boolean {
    return this.editingUserId() === user.userId;
  }

  private loadProfileForm(): void {
    this.profileMessage.set('');
    this.passwordMessage.set('');
    this.showAdminPassword.set(false);
    this.securityForm.reset({ password: '', confirmPassword: '' });
    const admin = this.currentAdmin();
    if (!admin) {
      return;
    }

    this.profileForm.setValue({
      firstName: admin.firstName,
      paternalLastName: admin.paternalLastName,
      maternalLastName: admin.maternalLastName,
      birthDate: this.toDateInputValue(admin.birthDate),
      gender: admin.gender,
      email: admin.email,
      mobilePhone: admin.mobilePhone,
      profession: admin.profession
    });
  }

  updateProfile(): void {
    const admin = this.currentAdmin();
    if (!admin?.userId) {
      this.profileMessage.set('No se pudo identificar al administrador autenticado.');
      return;
    }

    if (this.profileForm.invalid) {
      this.profileForm.markAllAsTouched();
      this.profileMessage.set('Completa correctamente todos los campos obligatorios.');
      return;
    }

    const formValue = this.profileForm.getRawValue();
    const profileData: User = {
      ...admin,
      firstName: formValue.firstName,
      paternalLastName: formValue.paternalLastName,
      maternalLastName: formValue.maternalLastName,
      birthDate: this.toBackendDate(this.profileForm.controls.birthDate.value),
      gender: formValue.gender,
      email: formValue.email,
      mobilePhone: formValue.mobilePhone,
      profession: formValue.profession,
      doi: admin.doi,
      doiType: admin.doiType,
      userType: admin.userType,
      status: admin.status
    };
    this.savingProfile.set(true);
    this.profileMessage.set('');
    this.userService.updateProfile(admin.userId, profileData).subscribe({
      next: updatedAdmin => {
        this.savingProfile.set(false);
        this.adminProfile.set(updatedAdmin);
        this.profileMessage.set('Tus datos se actualizaron correctamente.');
        this.loadUsers();
      },
      error: () => {
        this.savingProfile.set(false);
        this.profileMessage.set('No se pudo actualizar tu información.');
      }
    });
  }

  updateAdminPassword(): void {
    const admin = this.currentAdmin();
    if (!admin?.userId) {
      this.passwordMessage.set('No se pudo identificar al administrador autenticado.');
      return;
    }

    if (this.securityForm.invalid || !this.securityForm.controls.password.value.trim()) {
      this.securityForm.markAllAsTouched();
      this.passwordMessage.set(this.securityForm.hasError('passwordMismatch')
        ? 'Las contraseñas no coinciden.'
        : 'Ingresa y confirma la nueva contraseña.');
      return;
    }

    this.savingPassword.set(true);
    this.passwordMessage.set('');
    this.userService.update(admin.userId, {
      ...admin,
      password: this.securityForm.controls.password.value
    }).subscribe({
      next: () => {
        this.savingPassword.set(false);
        this.passwordSuccessModal.set(true);
        this.securityForm.reset({ password: '', confirmPassword: '' });
        this.showAdminPassword.set(false);
      },
      error: () => {
        this.savingPassword.set(false);
        this.passwordMessage.set('No se pudo actualizar la contraseña.');
      }
    });
  }

  closePasswordSuccessModal(): void {
    this.passwordSuccessModal.set(false);
    this.document.defaultView?.location.reload();
  }

  private registrationPayload(): StandardUserRegistrationRequest {
    const document = this.legalDocument();
    if (!document) {
      throw new Error('Legal document is required for registration.');
    }

    return {
      ...this.personalDataPayload(),
      legalAcceptance: {
        contentHash: document.contentHash,
        accepted: true
      }
    };
  }

  private personalDataPayload(): Omit<StandardUserRegistrationRequest, 'legalAcceptance'> {
    const formValue = this.userForm.getRawValue();
    return {
      firstName: formValue.firstName,
      paternalLastName: formValue.paternalLastName,
      maternalLastName: formValue.maternalLastName,
      doi: formValue.doi,
      doiType: formValue.doiType,
      birthDate: this.toBackendDate(formValue.birthDate),
      gender: formValue.gender,
      email: formValue.email,
      mobilePhone: formValue.mobilePhone,
      profession: formValue.profession
    };
  }

  private apiErrorCode(error: unknown): string | null {
    if (!(error instanceof HttpErrorResponse)) {
      return null;
    }
    const body = error.error as { code?: unknown } | null;
    return typeof body?.code === 'string' ? body.code : null;
  }

  private apiErrorMessage(error: unknown): string | null {
    if (!(error instanceof HttpErrorResponse)) {
      return null;
    }
    const body = error.error as { message?: unknown } | null;
    return typeof body?.message === 'string' ? body.message : null;
  }

  private showPdfError(message: string): void {
    this.pdfErrorMessage.set(message);
    window.setTimeout(() => this.pdfErrorMessage.set(message), 0);
  }

  private handleExpiredStandardSession(): void {
    this.clearStandardState();
    this.accessForm.reset({ doiType: 'DNI', doi: '' });
    this.view.set('home');
    this.accessMessage.set('Tu sesión expiró. Identifícate nuevamente.');
    this.scrollToTop();
  }
  private standardStorage(): Storage | null {
    if (typeof window === 'undefined') {
      return null;
    }

    try {
      return window.localStorage;
    } catch {
      return null;
    }
  }

  private standardPredictionCount(): number {
    const storedCount = Number(this.standardStorage()?.getItem(standardPredictionCountKey));
    return Number.isInteger(storedCount) && storedCount >= 0 ? storedCount : 0;
  }

  private resetStandardPredictionCount(): void {
    const storage = this.standardStorage();
    storage?.setItem(standardPredictionCountKey, '0');
    storage?.removeItem(standardLastCountedAnalysisKey);
    this.predictionLimitModal.set(false);
  }

  private countStandardPrediction(analysisId: string, countKey = analysisId): void {
    if (this.adminAuthenticated() || this.standardStorage()?.getItem(standardLastCountedAnalysisKey) === countKey) {
      return;
    }

    const storage = this.standardStorage();
    const count = this.standardPredictionCount();
    storage?.setItem(standardPredictionCountKey, String(Math.min(standardPredictionLimit, count + 1)));
    storage?.setItem(standardLastCountedAnalysisKey, countKey);
  }

  private removeStandardPredictionCount(): void {
    const storage = this.standardStorage();
    storage?.removeItem(standardPredictionCountKey);
    storage?.removeItem(standardLastCountedAnalysisKey);
  }

  private clearStandardState(): void {
    this.csrfService.clear();
    this.standardAccessState.set('UNIDENTIFIED');
    this.legalDocument.set(null);
    this.legalLoading.set(false);
    this.legalError.set('');
    this.consentChecked.set(false);
    this.consentSaving.set(false);
    this.consentMessage.set('');
    this.analysisForm.reset({ description: '' });
    this.pdfErrorMessage.set('');
    this.analysisMessage.set('');
    this.analysisResult.set(null);
    this.diagnosticReport.set(null);
    this.analysisGuidance.set(null);
    this.reportLoadError.set('');
    this.selectedPdf.set(null);
    this.selectedAudio.set(null);
    this.submittingAnalysis.set(false);
    this.clearPendingAnalysisIntent();
  }
}
