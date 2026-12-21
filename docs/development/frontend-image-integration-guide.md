# IDENTIPAT-IA — Guía de integración del frontend con el análisis de imágenes

**Versión:** 1.1 — 03/12/2026  
**Destinatario:** responsable del frontend Angular de IDENTIPAT-IA  
**Destino recomendado en el repositorio:** `docs/development/frontend-image-integration-guide.md`  
**Base verificada:** rama `develop`, commit `ff38042134d21627fc86a3a1e526fa6b5ec3c7fe`  
**Estado:** backend F1 y F2 integrados; prueba real desde Swagger con resultado `COMPLETED` satisfactoria; integración Angular pendiente.

## 1. Objetivo y responsabilidades

Integrar la modalidad `IMAGE` en la experiencia de análisis existente, con la menor alteración posible de los flujos `TEXT`, `PDF` y `AUDIO`.

El **frontend Angular** selecciona una imagen, muestra su previsualización, permite una descripción opcional, invoca al **backend Java**, consulta el estado del análisis y utiliza los componentes existentes para mostrar resultados, reporte y orientaciones.

El **backend Java** valida la solicitud, autentica o resuelve la sesión, aplica consentimiento, límites e idempotencia, orquesta el preprocessing Python, persiste la imagen normalizada y ejecuta el análisis con Gemini multimodal mediante el worker.

**El frontend NO debe:** invocar `/v1/image/normalize`, conectarse directamente al contenedor Python, comunicarse con Gemini, enviar base64, realizar OCR, normalizar imágenes para persistencia ni cambiar el esquema `analysis-result/3.0`.

## 2. Estado de desarrollo local y arranque

Los siguientes scripts están disponibles en `develop` y **ya establecen** `$env:ANALYSIS_IMAGE_ENABLED = "true"` después de cargar el `.env` privado:

| Script | Uso |
|---|---|
| `scripts/run-backend-dev-ps51.ps1` | Compila Angular, integra los estáticos y arranca Java contra la base DEV V18 ya aprovisionada. |
| `scripts/run-dev-hot-reload-ps51.ps1` | Arranca Java contra la misma base DEV V18 y sirve Angular con *hot reload*. **Recomendado para trabajo visual.** |

En una máquina nueva, prepara la base una vez mediante el [setup DEV V18](../operations/F2-BD-01F-provisioning.md#primera-instalación-en-una-máquina-nueva).

Preparación:

```powershell
# Desde la raíz del repositorio

git switch develop
git pull --ff-only origin develop

# Usar solo uno de los dos scripts a la vez.
.\scripts\run-dev-hot-reload-ps51.ps1
```

Se requiere un `.env` local correctamente configurado, Docker Desktop operativo y las herramientas de desarrollo del proyecto. Para inferencias reales, verificar que el `.env` contiene `IDENTIPAT_AI_ENABLED=true`, `IDENTIPAT_AI_PROVIDER=gemini`, las variables de Vertex AI y `GOOGLE_APPLICATION_CREDENTIALS` apuntando a credenciales locales válidas. No versionar credenciales ni `.env`.

Los scripts lanzan el servicio Python; **no** debe levantarse manualmente otro proceso en el mismo puerto 8090. La ruta Swagger local, usando el puerto por defecto, es:

`http://localhost:8082/swagger-ui/index.html`

**Importante:** `backend/src/main/resources/application.yml` conserva `enabled: ${ANALYSIS_IMAGE_ENABLED:false}`. La modalidad queda habilitada por los **scripts DEV**, no de forma global para QA o producción. Si Java se inicia por otra vía sin esa variable, la ruta responderá `503 IMAGE_ANALYSIS_UNAVAILABLE`.

## 3. Contrato HTTP público

`environment.apiBaseUrl` es `''`; las rutas de API comienzan desde `/`, sin prefijo adicional.

| Acción | Método | Ruta relativa a `apiBaseUrl` |
|---|---|---|
| Crear análisis IMAGE | `POST` | `/analyses/image` |
| Consultar estado y resultado | `GET` | `/analyses/{analysisId}` |
| Obtener reporte diagnóstico | `GET` | `/analyses/{analysisId}/report` |
| Obtener orientación | `GET` | `/analyses/{analysisId}/guidance` |
| Descargar PDF del reporte | `GET` | `/analyses/{analysisId}/report.pdf` |
| Solicitar token CSRF (STANDARD) | `GET` | `/standard-session/csrf` |

El endpoint de imágenes **no es streaming**: el `POST` devuelve `202` cuando el servidor validó, normalizó y persistió el archivo; el procesamiento LLM continúa asíncronamente.

### 3.1 Solicitud multipart

```http
POST /analyses/image
Idempotency-Key: <UUID-v4-canónico>
Content-Type: multipart/form-data; boundary=<generado-por-el-navegador>
```

| Campo | Obligatorio | Tipo | Descripción |
|---|---|---|---|
| `file` | Sí | Archivo binario | **Exactamente una** imagen JPEG o PNG. MIME `image/jpeg` o `image/png`. Máximo predeterminado de 5 242 880 bytes (5 MiB). |
| `description` | No | Texto | Hasta **20 000 puntos de código Unicode** después de normalización. Puede omitirse o enviarse vacía. |

La imagen debe tener estructura decodificable, firma coherente con MIME y no superar **20 000 000 píxeles** (ancho × alto), por defecto. Además, el binario **normalizado** tampoco puede superar 5 MiB: una imagen de entrada pequeña puede fallar si se expande en la normalización.

**No establecer manualmente `Content-Type` al usar `FormData`**: Angular/navegador debe generar el `boundary`.

### 3.2 Respuesta de aceptación

HTTP **`202 Accepted`**, ejemplo ilustrativo:

```json
{
  "analysisId": "9d2bb62c-8b16-4d46-a9cd-852950c18060",
  "status": "RECEIVED",
  "createdAt": "2026-12-03T15:00:00Z"
}
```

Headers relevantes:

- `Location: /analyses/{analysisId}`
- `Retry-After: <segundos>` (frecuencia recomendada de consulta, por defecto alrededor de 2 s).

El `analysisId` se obtiene del **body** y alimenta los mecanismos actuales de polling/reanudación. El `202` no implica que Gemini haya concluido.

## 4. Seguridad: diferencias STANDARD y ADMIN

### STANDARD (usuario final sin login)

- Requiere una **sesión temporal activa** y consentimiento legal vigente; no utiliza JWT.
- Enviar cookie de sesión con `withCredentials: true`.
- Para el `POST`, obtener CSRF mediante `CsrfService.ensureToken()` y transmitir `X-XSRF-TOKEN` usando `CsrfService.headers()`.
- Los `GET` de análisis/reporte necesitan la cookie (`withCredentials: true`) y no necesitan encabezado CSRF.
- La consulta se aísla por `session_id`: no es posible leer análisis de una sesión distinta.

### ADMIN

- Enviar `Authorization: Bearer <JWT>` en `POST` y `GET`.
- No usar la cookie STANDARD ni CSRF para estos endpoints.
- El header `Authorization` selecciona acceso ADMIN; un token inválido no provoca *fallback* a STANDARD.

Reutilizar el comportamiento que ya existe en `StandardAnalysisService.createPdfAnalysis()` y `getAnalysis()`.

## 5. Ejemplo Angular listo para incorporar al servicio

**Archivo:** `frontend/src/app/services/standard-analysis.service.ts`.

La clase ya importa `Observable`, `switchMap`, `HttpClient` y contiene `http`, `csrf` y `endpoint`. Añadir el método siguiente **sin sustituir los de texto/PDF/audio**:

```typescript
createImageAnalysis(
  file: File,
  description: string | null,
  idempotencyKey: string,
  accessToken = ''
): Observable<AnalysisCreatedResponse> {
  const body = new FormData();
  body.append('file', file, file.name);
  if (description?.trim()) {
    body.append('description', description);
  }

  if (accessToken) {
    return this.http.post<AnalysisCreatedResponse>(
      `${this.endpoint}/analyses/image`,
      body,
      {
        headers: {
          Authorization: `Bearer ${accessToken}`,
          'Idempotency-Key': idempotencyKey
        }
      }
    );
  }

  return this.csrf.ensureToken().pipe(
    switchMap(() => this.http.post<AnalysisCreatedResponse>(
      `${this.endpoint}/analyses/image`,
      body,
      {
        headers: this.csrf.headers().set('Idempotency-Key', idempotencyKey),
        withCredentials: true
      }
    ))
  );
}
```

**Importante:** este ejemplo se integra con el servicio existente, pero no implementa validaciones UI, gestión de estados ni tratamiento de errores; esas responsabilidades permanecen en los componentes y orquestación actuales.

## 6. Polling y respuesta de resultado

Después del `202`, consultar la ruta ya existente:

```http
GET /analyses/{analysisId}
```

Estados posibles: `RECEIVED`, `PREPROCESSING`, `ANALYZING`, `COMPLETED`, `FAILED`.

Cuando termine:

- `COMPLETED`: `result` contiene `analysis-result/3.0`. Reutilizar la visualización y los endpoints actuales de reporte/orientación.
- `FAILED`: la consulta devuelve normalmente HTTP `200`, con `status: "FAILED"` y `failure: { code, message }`. No tratarlo como un error HTTP de transporte.
- Estados intermedios: mostrar espera/progreso y continuar `GET`; **no repetir el POST** si ya se conoce `analysisId`.

Ejemplo **abreviado y representativo** de una respuesta real exitosa observada en DEV el 03/12/2026 (se anonimiza el identificador; se omite el resto de campos de diagnóstico):

```json
{
  "analysisId": "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx",
  "inputType": "IMAGE",
  "status": "COMPLETED",
  "result": {
    "schemaVersion": "analysis-result/3.0",
    "summary": "Se identificó un objeto con características de cepillo representado mediante dibujos técnicos numerados...",
    "protectionOptions": [
      { "type": "UTILITY_MODEL", "applicability": "POSSIBLE" },
      { "type": "INDUSTRIAL_DESIGN", "applicability": "POSSIBLE" }
    ]
  },
  "failure": null
}
```

**Nota:** se han abreviado objetos anidados. Este JSON sirve para entender el flujo y **no** debe utilizarse como fixture completo validado por el schema. La inferencia real llegó a `COMPLETED` en aproximadamente 21 s; la duración varía según el modelo y carga. La estructura de respuesta completa ya está tipada en el frontend (`AnalysisResponse` y `AnalysisResult`).

## 7. Idempotencia y reanudación

La app ya genera un `Idempotency-Key` UUID v4; **mantener esa práctica**.

El fingerprint de imagen en backend depende de **tipo IMAGE, MIME canónico, bytes originales y descripción normalizada**. Por tanto:

1. Mismo archivo y misma descripción normalizada, durante un reintento incierto: **misma clave**.
2. Nuevo archivo, cambio real de descripción o cambio de modalidad: **clave nueva**.
3. Si ya conocemos `analysisId`, ante caída de polling usar `GET` para reanudar, sin repetir la carga de imagen.
4. Si el POST quedó sin respuesta, se puede reintentar con la misma clave y payload. Un `409 IDEMPOTENCY_REQUEST_IN_PROGRESS` exige respetar `Retry-After`.
5. Una misma clave con payload distinto responde `409 IDEMPOTENCY_KEY_CONFLICT`; no reutilizarla.

En `app.ts`, la identidad de la solicitud pendiente de IMAGE debe incluir **archivo + descripción**. Si el usuario edita la descripción luego de seleccionar una imagen, no puede mantenerse la clave de una solicitud diferente. Si el resultado ya está creado y solo falla la consulta, conservar el `analysisId` para continuar.

## 8. Errores relevantes de la API

El backend devuelve usualmente `{ timestamp, status, error, code, message }`. Manejar `code` cuando exista; no comparar textos de error.

| HTTP | `code` principal | Tratamiento en la UI |
|---|---|---|
| 400 | `INVALID_IDEMPOTENCY_KEY` / `IDEMPOTENCY_KEY_REQUIRED` | Regenerar una clave UUID v4 válida cuando corresponda. |
| 401 | `STANDARD_SESSION_REQUIRED` / `ADMIN_AUTHENTICATION_REQUIRED` | Recuperar acceso/sesión; no reintentar indefinidamente. |
| 403 | Rechazo CSRF | Renovar token y recuperar la sesión según flujo existente. |
| 409 | `IDEMPOTENCY_KEY_CONFLICT` | Payload cambiado con la misma clave; nueva intención/clave. |
| 409 | `IDEMPOTENCY_REQUEST_IN_PROGRESS` | Solicitud en recepción; respetar `Retry-After`. |
| 409 | Consentimiento pendiente o desactualizado | Volver al flujo legal existente. |
| 413 | `IMAGE_TOO_LARGE` | Informar límite de 5 MiB (valor DEV actual). |
| 415 | `UNSUPPORTED_IMAGE_MEDIA_TYPE` | Solo JPEG o PNG. |
| 422 | `INVALID_IMAGE` | Imagen ausente, corrupta o ilegible. |
| 422 | `IMAGE_DIMENSION_LIMIT_EXCEEDED` | Supera 20 megapíxeles. |
| 422 | `INVALID_IMAGE_DESCRIPTION` | Descripción mayor a 20 000 puntos de código. |
| 429 | `ANALYSIS_QUOTA_EXCEEDED` / `ANALYSIS_ALREADY_ACTIVE` | Límite de uso o análisis activo. |
| 503 | `IMAGE_ANALYSIS_UNAVAILABLE` | Flag apagado, IA deshabilitada o proveedor no multimodal. |
| 503 | `PREPROCESSING_SERVICE_UNAVAILABLE` | Python no disponible o error de comunicación. |
| 503 | `ANALYSIS_CAPACITY_EXCEEDED` | Capacidad del servidor temporalmente agotada. |

Ante `FAILED` en el polling, utilizar el objeto **`failure`** y los mensajes institucionales ya existentes.

## 9. Cambios esperados en el frontend actual

| Archivo | Cambio esperado |
|---|---|
| `frontend/src/app/services/standard-analysis.service.ts` | Agregar `createImageAnalysis(...)` reutilizando el patrón de `createPdfAnalysis()`. |
| `frontend/src/app/app.ts` | Extender `AnalysisIntentType` a `IMAGE`; `selectedImage`; despacho POST; integración de descripción, idempotencia y reanudación; limpieza de estado. |
| `frontend/src/app/components/standard-analysis-page/standard-analysis-page.ts` | Incorporar inputs/outputs para imagen y eventos de seleccionar, retirar o reemplazar; drag & drop si se adopta en la UI. |
| `frontend/src/app/components/standard-analysis-page/standard-analysis-page.html` | Selector JPG/PNG, miniatura, descripción opcional, botón explícito y validaciones/errores accesibles. |
| Specs de Angular | Nuevas pruebas IMAGE y regresión TEXT/PDF/AUDIO. |

Puntos de atención al integrar con la UI existente:

- `AnalysisIntentType` actualmente contempla solo `TEXT | PDF | AUDIO`.
- `analysisForm.description` impone `required` y `minLength(20)` para texto. En IMAGE debe poder estar **completamente vacía** y seguir respetando el máximo de 20 000 puntos de código; no relajar la validación de TEXT.
- La vista hoy sustituye el textarea cuando hay un PDF/audio seleccionado. Para IMAGE debe mostrar simultáneamente **miniatura + descripción opcional**.
- `selectPdf()` realiza envío automático. **No aplicar autoenvío para IMAGE**: después de seleccionar debe permitirse escribir o editar la descripción.
- Mantener una única modalidad seleccionada a la vez. Reemplazar/retirar la imagen debe limpiar la intención pendiente pertinente.
- Si se usa `URL.createObjectURL(file)` para previsualización, ejecutar `URL.revokeObjectURL` al reemplazar, finalizar o destruir la vista.
- Cualquier etiqueta/filtro/tipo que asuma solo TEXT/PDF/AUDIO debe admitir `IMAGE`.
- Conservar funcionales el reporte diagnóstico, las orientaciones y la descarga PDF ya implementados.

## 10. Criterios de aceptación de la integración Angular

- [ ] Seleccionar **solo** JPG/JPEG o PNG; mostrar previsualización y acciones de retirar/reemplazar.
- [ ] Permitir descripción completamente vacía, o texto de hasta 20 000 puntos de código.
- [ ] Validar formato y tamaño antes de enviar (sin depender solo de la extensión); respetar que el backend es autoridad final.
- [ ] Enviar exactamente una parte `file` y `description` cuando aplique, usando `FormData` y sin `Content-Type` manual ni base64.
- [ ] STANDARD: cookie y CSRF; ADMIN: JWT Bearer. Mantener flujos de sesión y consentimiento.
- [ ] Recibir `202`, guardar `analysisId`, consultar estados y mostrar `COMPLETED`/`FAILED` correctamente.
- [ ] No duplicar POST al reanudar; aplicar reglas de idempotencia al cambiar archivo o descripción.
- [ ] Mostrar de manera específica errores 400/401/403/409/413/415/422/429/503.
- [ ] Deshabilitar/envío seguro durante una solicitud en curso y evitar estados cruzados entre modalidades.
- [ ] Regresión satisfactoria TEXT, PDF, AUDIO y resultados/reportes; tests Angular y Frontend CI verdes.

## 11. Validación conjunta con backend

El backend ya fue probado desde Swagger con una imagen de dibujo técnico de cepillo. El análisis terminó con `inputType=IMAGE`, `status=COMPLETED`, `schemaVersion=analysis-result/3.0`, y opciones orientativas `UTILITY_MODEL` e `INDUSTRIAL_DESIGN`. Esto valida un caso real de integración local con el proveedor configurado, **no** sustituye las pruebas E2E del frontend ni acredita todavía la calidad jurídica general del modelo.

Para la primera prueba Angular se recomienda una imagen de **prueba/sintética sin datos personales**, tanto con descripción como sin ella; el compañero puede verificar el `202`, seguir con `GET` y visualizar el reporte resultante. No usar imágenes confidenciales de usuarios ni habilitar la modalidad en QA/producción sin validación operativa/institucional.

## 12. Referencias de código y coordinación

- `backend/src/main/java/com/mnk/identipatia/analysis/controller/AnalysisController.java`
- `backend/src/main/java/com/mnk/identipatia/analysis/service/AnalysisApplicationService.java`
- `backend/src/main/java/com/mnk/identipatia/analysis/service/AnalysisIdempotencyService.java`
- `backend/src/main/java/com/mnk/identipatia/config/SecurityConfig.java`
- `backend/src/main/java/com/mnk/identipatia/controller/StandardSessionController.java`
- `frontend/src/app/services/standard-analysis.service.ts`
- `frontend/src/app/services/csrf.service.ts`
- `frontend/src/app/app.ts`
- `frontend/src/app/components/standard-analysis-page/standard-analysis-page.ts`
- `frontend/src/app/components/standard-analysis-page/standard-analysis-page.html`
- `scripts/run-backend-dev-ps51.ps1`
- `scripts/run-dev-hot-reload-ps51.ps1`

**Alcance del handoff:** el compañero implementa la interfaz y sus pruebas; el responsable del backend atiende discrepancias reales del contrato y las pruebas de integración conjuntas. No modificar endpoints públicos ni las reglas institucionales del prompt para resolver solamente un cambio visual.
