import { FormControl, FormGroup, Validators } from '@angular/forms';
import { provideZonelessChangeDetection } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { StandardAnalysisPageComponent } from './standard-analysis-page';

describe('StandardAnalysisPageComponent', () => {
  it('rotates through distinct curiosities every six seconds while analysis is submitting', () => {
    jasmine.clock().install();
    TestBed.configureTestingModule({
      imports: [StandardAnalysisPageComponent],
      providers: [provideZonelessChangeDetection()]
    });
    const fixture = TestBed.createComponent(StandardAnalysisPageComponent);
    const component = fixture.componentInstance;
    component.analysisForm = new FormGroup({
      description: new FormControl('', [Validators.required])
    });
    fixture.componentRef.setInput('submittingAnalysis', true);
    fixture.detectChanges();

    const paragraph = () => fixture.nativeElement.querySelector('.analysis-fact p')?.textContent.trim();
    const firstCuriosity = paragraph();
    jasmine.clock().tick(6_000);
    fixture.detectChanges();

    expect(component.curiosities).toContain(firstCuriosity);
    expect(paragraph()).not.toBe(firstCuriosity);

    fixture.componentRef.setInput('submittingAnalysis', false);
    fixture.detectChanges();
    fixture.destroy();
    jasmine.clock().uninstall();
  });

  it('renders the analysis form and emits submit without owning its orchestration', () => {
    TestBed.configureTestingModule({
      imports: [StandardAnalysisPageComponent],
      providers: [provideZonelessChangeDetection()]
    });
    const fixture = TestBed.createComponent(StandardAnalysisPageComponent);
    const component = fixture.componentInstance;
    component.analysisForm = new FormGroup({
      description: new FormControl('', [Validators.required])
    });
    component.adminAuthenticated = true;
    fixture.detectChanges();

    const submit = jasmine.createSpy('submit');
    component.submitAnalysis.subscribe(submit);
    const form = fixture.nativeElement.querySelector('form') as HTMLFormElement;
    form.dispatchEvent(new Event('submit'));

    expect(fixture.nativeElement.textContent).toContain('Cuéntanos qué quieres proteger');
    expect(fixture.nativeElement.querySelector('#description')).not.toBeNull();
    expect(submit).toHaveBeenCalledTimes(1);
  });

  it('allows submitting an image without a description', () => {
    TestBed.configureTestingModule({
      imports: [StandardAnalysisPageComponent],
      providers: [provideZonelessChangeDetection()]
    });
    const fixture = TestBed.createComponent(StandardAnalysisPageComponent);
    const component = fixture.componentInstance;
    component.analysisForm = new FormGroup({
      description: new FormControl('', [Validators.required])
    });
    fixture.componentRef.setInput('selectedImage', new File(['image'], 'creation.png', { type: 'image/png' }));
    fixture.detectChanges();

    const submit = jasmine.createSpy('submit');
    component.submitAnalysis.subscribe(submit);
    (fixture.nativeElement.querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'));
    fixture.detectChanges();

    expect(submit).toHaveBeenCalledTimes(1);
    expect(fixture.nativeElement.querySelector('#description').getAttribute('placeholder'))
      .toBe('Escribe aquí la descripción de tu creación ...');

    fixture.destroy();
  });

  it('uses the default image description only when the description is empty', () => {
    TestBed.configureTestingModule({
      imports: [StandardAnalysisPageComponent],
      providers: [provideZonelessChangeDetection()]
    });
    const fixture = TestBed.createComponent(StandardAnalysisPageComponent);
    const component = fixture.componentInstance;
    const description = new FormControl('   ', [Validators.required]);
    component.analysisForm = new FormGroup({ description });
    fixture.componentRef.setInput('selectedImage', new File(['image'], 'creation.png', { type: 'image/png' }));
    fixture.detectChanges();

    const submit = jasmine.createSpy('submit');
    let submittedDescription: unknown;
    component.submitAnalysis.subscribe(() => {
      submittedDescription = description.value;
      submit();
    });
    (fixture.nativeElement.querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'));

    expect(submittedDescription).toBe('quiero proteger la propiedad intelectual del elemento gráfico de la imagen y de existir texto en la imagen considerarlo también en el análisis');
    expect(description.value).toBe('   ');
    expect(submit).toHaveBeenCalledTimes(1);

    description.setValue('Descripción proporcionada por el usuario');
    (fixture.nativeElement.querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'));
    expect(description.value).toBe('Descripción proporcionada por el usuario');
    expect(submit).toHaveBeenCalledTimes(2);

    fixture.destroy();
  });

  it('emits an image pasted from the clipboard', () => {
    TestBed.configureTestingModule({
      imports: [StandardAnalysisPageComponent],
      providers: [provideZonelessChangeDetection()]
    });
    const fixture = TestBed.createComponent(StandardAnalysisPageComponent);
    const component = fixture.componentInstance;
    component.analysisForm = new FormGroup({
      description: new FormControl('', [Validators.required])
    });
    fixture.detectChanges();

    const image = new File(['image'], 'snipping-tool.png', { type: 'image/png' });
    const getAsFile = jasmine.createSpy('getAsFile').and.returnValue(image);
    const paste = new Event('paste', { cancelable: true }) as ClipboardEvent;
    Object.defineProperty(paste, 'clipboardData', {
      value: { items: [{ kind: 'file', type: 'image/png', getAsFile }] }
    });
    const dropped = jasmine.createSpy('dropped');
    component.imageDropped.subscribe(dropped);

    fixture.nativeElement.querySelector('.pdf-drop-zone').dispatchEvent(paste);

    expect(paste.defaultPrevented).toBeTrue();
    expect(dropped).toHaveBeenCalledWith(image);
  });

  it('resolves the interior banner relative to the deployed application base', () => {
    TestBed.configureTestingModule({
      imports: [StandardAnalysisPageComponent],
      providers: [provideZonelessChangeDetection()]
    });
    const fixture = TestBed.createComponent(StandardAnalysisPageComponent);
    const component = fixture.componentInstance;
    component.analysisForm = new FormGroup({
      description: new FormControl('', [Validators.required])
    });
    fixture.detectChanges();

    const banner = fixture.nativeElement.querySelector('.home-banner') as HTMLElement;
    expect(banner.style.backgroundImage).toContain('banner-interior.png');
  });

  it('shows and dismisses the oversized PDF modal', () => {
    TestBed.configureTestingModule({
      imports: [StandardAnalysisPageComponent],
      providers: [provideZonelessChangeDetection()]
    });
    const fixture = TestBed.createComponent(StandardAnalysisPageComponent);
    const component = fixture.componentInstance;
    component.analysisForm = new FormGroup({
      description: new FormControl('', [Validators.required])
    });
    component.pdfErrorMessage = 'El archivo supera el peso máximo permitido de 10 MiB.';
    fixture.detectChanges();

    const dismissed = jasmine.createSpy('dismissed');
    component.dismissPdfTooLarge.subscribe(dismissed);
    expect(fixture.nativeElement.querySelector('[role="dialog"]')?.textContent).toContain('El archivo supera el peso máximo permitido de 10 MiB.');
    (fixture.nativeElement.querySelector('.pdf-limit-modal button') as HTMLButtonElement).click();

    expect(dismissed).toHaveBeenCalledTimes(1);
  });

  it('renders specific PDF validation messages in the modal', () => {
    TestBed.configureTestingModule({
      imports: [StandardAnalysisPageComponent],
      providers: [provideZonelessChangeDetection()]
    });
    const fixture = TestBed.createComponent(StandardAnalysisPageComponent);
    const component = fixture.componentInstance;
    component.analysisForm = new FormGroup({
      description: new FormControl('', [Validators.required])
    });

    const messages = [
      'El PDF está cifrado o protegido por contraseña.',
      'El archivo no es un PDF válido o está dañado.',
      'El archivo seleccionado no tiene un formato PDF compatible.',
      'El servicio de procesamiento de PDF no está disponible temporalmente.'
    ];

    for (const message of messages) {
      fixture.componentRef.setInput('pdfErrorMessage', message);
      fixture.detectChanges();
      expect(fixture.nativeElement.querySelector('[role="dialog"]')?.textContent).toContain(message);
    }
  });

  it('blocks PDF submission until limits are loaded and exposes a retry action', () => {
    TestBed.configureTestingModule({
      imports: [StandardAnalysisPageComponent],
      providers: [provideZonelessChangeDetection()]
    });
    const fixture = TestBed.createComponent(StandardAnalysisPageComponent);
    const component = fixture.componentInstance;
    component.analysisForm = new FormGroup({
      description: new FormControl('', [Validators.required])
    });
    component.selectedPdf = new File(['pdf'], 'archivo.pdf', { type: 'application/pdf' });
    component.pdfLimitsError = 'No se pudieron cargar los límites actuales del PDF.';
    fixture.detectChanges();

    const retry = jasmine.createSpy('retry');
    component.retryPdfAnalysisLimits.subscribe(retry);
    expect((fixture.nativeElement.querySelector('button[type="submit"]') as HTMLButtonElement).disabled).toBeTrue();
    (fixture.nativeElement.querySelector('.pdf-limit-modal .primary-button') as HTMLButtonElement).click();

    expect(retry).toHaveBeenCalledTimes(1);
  });
});
