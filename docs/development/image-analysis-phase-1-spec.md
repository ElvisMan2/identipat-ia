# IDENTIPAT-IA — Especificación técnica Fase 1: contratos, dominio y backend de imágenes

**Versión:** 1.0 (aprobada)  
**Fecha:** 2026-12-01  
**Rama prevista:** `feature/image-analysis` (crear desde `develop` actualizado)  
**Referencia examinada:** `develop` — `3d98950f8b810f5607c8ad1512466c217208fef9`  
**Estado:** especificación técnica aprobada para la Fase 1. No autoriza inferencias LIVE, PR, merge ni despliegues.

## 1. Propósito y límites

Habilitar, en el dominio y los contratos backend de IDENTIPAT-IA, una modalidad futura de análisis de **una imagen JPEG/PNG con descripción opcional**, con persistencia durable del binario normalizado y trazabilidad, siguiendo el enfoque actualmente usado para PDF. El análisis final utilizará Gemini de forma multimodal y mantendrá el schema `analysis-result/3.0`, pero la integración real con Gemini y la implementación del procesamiento de imágenes corresponden a la **Fase 2**. El frontend corresponde a la Fase 3.

**Incluido en Fase 1:** contrato HTTP, `AnalysisInputType.IMAGE`, propiedades y bandera de habilitación, validaciones superficiales y límites, idempotencia, admisión, persistencia en tabla nueva, contratos del puerto de normalización, control de flujo seguro del worker, retención, errores públicos y pruebas automatizadas con dobles de prueba.

**Excluido:** decodificación/normalización real en Python, OCR, modelo visual local, cambios al adaptador de Gemini para permitir imágenes, nuevo prompt de imagen, edición de Angular, inferencias reales, cambios a `analysis-result/3.0`, endpoint público de descarga de imagen, múltiples imágenes, HEIC/WebP y despliegue QA.

**Regla de activación:** `ANALYSIS_IMAGE_ENABLED=false` por defecto. Mientras no estén listas las fases 2 y 3, el endpoint responde **503 `IMAGE_ANALYSIS_UNAVAILABLE`** sin admitir ni persistir solicitudes. No generar solicitudes `IMAGE` que queden condenadas a fallar en el worker. En pruebas automatizadas puede usarse un puerto de normalización falso y un proveedor falso que declaren disponibilidad.

## 2. Hallazgos de código que condicionan el diseño

1. `AnalysisController` ya gestiona `POST /analyses/text`, `/pdf` y `/audio`, con contexto STANDARD (sesión, CSRF y consentimiento) o ADMIN (Bearer JWT), `Idempotency-Key` y respuesta `202 Accepted` con `Location`.
2. `AnalysisApplicationService.createPdf()` valida archivo, realiza claim de idempotencia, reserva capacidad, solicita `PreprocessingServiceClient.inspectPdf()`, confirma la creación y persiste PDF.
3. `AnalysisCreationPersistenceService.create()` impone `(inputType == PDF) == (pdfDocument != null)`; el payload y tabla PDF no son genéricos.
4. `AnalysisAttemptService.prepareInput()` dirige todos los tipos distintos de `PDF` al prompt textual. Se requiere un despacho exhaustivo para evitar que `IMAGE` sea interpretado como texto.
5. `GeminiGenerativeAiProvider.supportsAttachment()` actualmente solo permite `application/pdf`, aunque `AiAttachment` y `Part.fromBytes()` ya son genéricos.
6. `AnalysisPdfRetentionService` elimina únicamente PDF de análisis terminales después de la retención configurada.
7. Los checks `ck_analyses_input_type`, `ck_analysis_admissions_input_type` y `ck_analysis_idempotency_input_type` solo aceptan `TEXT`, `PDF`, `AUDIO`.

Fuentes: `backend/src/main/java/com/mnk/identipatia/analysis/{controller,service,worker,model}`, `backend/src/main/java/com/mnk/identipatia/ai`, migraciones `V3`, `V10`, `V11` y `V15`, en el commit citado.

## 3. Contrato público del endpoint (objetivo de Fase 1)

**Ruta:** `POST /identipat-ia/analyses/image` (el controller declara `/analyses/image` dentro del contexto Spring `/identipat-ia`).  
**Content-Type:** `multipart/form-data`.  
**Parámetros:**

| Nombre | Tipo | Obligatorio | Semántica |
|---|---|---|---|
| `file` | archivo binario | Sí | Exactamente una imagen JPEG o PNG |
| `description` | string | No | Contexto opcional aportado por el usuario; solo se aplica a este análisis |
| `Idempotency-Key` | header UUID v4 canónico | Según configuración actual | Semántica idéntica a los endpoints existentes |

**Autorización:**
- STANDARD: sesión temporal, consentimiento vigente y CSRF; mismas reglas que `POST /analyses/pdf`.
- ADMIN: Bearer JWT, mismos límites de visibilidad que las otras modalidades.
- No permitir rutas directas Angular → Python o Angular → Gemini.

**Admisión exitosa (disponible al completar Fase 2):** `202 Accepted`, body `AnalysisCreatedResponse` existente (`analysisId`, `status=RECEIVED`, `createdAt`), header `Location=/identipat-ia/analyses/{id}`, `Retry-After` igual al existente. Consultar con `GET /analyses/{analysisId}` y consumir el resultado/reportes actuales. `inputType=IMAGE` en la respuesta.

**Disponibilidad en Fase 1:** aun existiendo la ruta, **503 `IMAGE_ANALYSIS_UNAVAILABLE`** por bandera desactivada o dependencias de tratamiento multimodal no disponibles; no se consumen cuotas ni se escribe una fila de análisis. Un doble de prueba que simule todas las dependencias permite verificar el camino `202` en tests, no en QA real.

**Semántica de descripción:** `null`, ausente, vacío o solo espacios equivalen a **sin descripción**; usar `TextNormalizer.normalize(...)` o una canonicalización equivalente consistente. Texto no vacío de **1 a 20 000 caracteres Unicode** (contados por code points), sin exigir el mínimo de 20 del análisis exclusivamente textual. No usar la descripción como sustituto de la imagen ni inventar funcionamiento que no sea observable. El prompt específico lo detallará en Fase 2.

## 4. Reglas de validación del archivo

### 4.1 Primera barrera en Java (Fase 1)

- `file` presente y no vacío; una sola parte de imagen aceptada.
- MIME permitido: `image/jpeg` o `image/png`; si se admite `image/jpg` como alias de transporte, normalizarlo a `image/jpeg` y documentarlo explícitamente; no aceptar cualquier `image/*`.
- Máximo **5 MiB = 5 242 880 bytes** para entrada original (`ANALYSIS_IMAGE_MAX_FILE_SIZE_BYTES`, valor inicial propuesto).
- Validación preliminar de firma: JPEG SOI (`FF D8 FF`) o PNG (8 bytes estándar). La firma es **insuficiente** como validación de integridad profunda.
- Rechazar MIME declarado incompatible con firma; no confiar en extensión o `Content-Type` del cliente como prueba definitiva.
- Respetar además el límite global Spring multipart; los máximos de PDF/audio ya existentes no deben reducirse por añadir IMAGE.
- Nunca loguear bytes, base64 ni contenido visual, y no confiar en el nombre original para rutas o persistencia.

### 4.2 Validación profunda: contrato preparado en Fase 1; implementación real en Fase 2

La inspección/normalización real corresponderá a Python, y debe garantizar:
- Decodificación completa con librería segura y actualizada; rechazo de imágenes truncadas, corruptas y bombas de descompresión.
- Ancho y alto mayores que cero y producto `width × height <= 20 000 000` píxeles, calculado con enteros suficientemente grandes.
- Orientación EXIF aplicada correctamente; EXIF y metadatos personales eliminados.
- Salida en JPEG o PNG, con MIME basado en bytes reales, no solo en extensión.
- Límite de **5 MiB** también para bytes normalizados (o un segundo límite configurable si se justifica después), para impedir expansión descontrolada.
- Devolver bytes normalizados y metadatos técnicos al backend; no almacenar archivos en Python ni enviar a Gemini.

**Puerto Java propuesto:** `ImagePreparationPort.prepare(byte[] originalBytes, String canonicalMediaType)` → `PreparedImage(content, mediaType, width, height, normalizationVersion, ...)`. En Fase 1 implementar contrato e inyección con adaptación **no disponible** por defecto, y usar un fake de pruebas. En Fase 2 conectar este puerto al endpoint privado de Python. No establecer en Fase 1 un protocolo externo rígido que obligue a JSON/base64; preferir en Fase 2 transferencia binaria y metadatos seguros.

## 5. Idempotencia, cuotas y operación asíncrona

1. Usar la misma infraestructura `AnalysisIdempotencyService` que texto/PDF/audio.
2. Definir `fingerprintImage` de forma separada y determinista: incluir dominio `IMAGE`, MIME canonizado, **bytes originales** y **descripción normalizada** en el hash HMAC enmarcado (`framed`) existente. No incorporar filename, timestamps ni bytes normalizados al fingerprint, pues una normalización puede evolucionar entre despliegues.
3. `null`, `""` y blancos de descripción deben producir el mismo fingerprint tras canonicalización. Cambiar texto o bytes con la misma clave debe devolver `409 IDEMPOTENCY_KEY_CONFLICT`.
4. El replay de una clave ya aceptada devuelve el mismo `analysisId`/`202` y no repite el procesamiento ni duplica filas `BYTEA`.
5. Usar `AnalysisAdmissionService.reserve(access, IMAGE)` y las **cuotas globales de STANDARD** y de activos ya vigentes, sin heredar la cuota adicional exclusiva de AUDIO. No introducir cuotas nuevas para imagen en esta fase.
6. Como PDF, la confirmación es transaccional: `analyses` + `analysis_inputs` + `analysis_image_documents` + registro de admisión y aceptación de idempotencia. Una excepción revierte la unidad y libera reserva/claim según el patrón actual.
7. No esperar a Gemini para devolver el `202`. El worker sigue siendo propietario de intentos, reintentos, lease, resultados y estados.

## 6. Modelo de datos y migración Flyway

### 6.1 `AnalysisInputType`

Agregar `IMAGE` sin renombrar ni reordenar los nombres persistidos `TEXT`, `PDF`, `AUDIO`.

### 6.2 Nueva migración

**Propuesta:** `backend/src/main/resources/db/migration/V16__analysis_image_documents.sql`, *sujeta a verificar que `V16` siga libre al iniciar el desarrollo*. Nunca modificar archivos Flyway ya desplegados (`V3`, `V10`, `V11`, `V15`).

**Ampliar constraints existentes con `IMAGE`:**

- `ck_analyses_input_type` en `analyses`.
- `ck_analysis_admissions_input_type` en `analysis_admissions`.
- `ck_analysis_idempotency_input_type` en `analysis_idempotency_keys`.

La migración debe usar `ALTER TABLE ... DROP CONSTRAINT` y `ADD CONSTRAINT` para sustituir las restricciones existentes, y preservar datos históricos. Confirmar los nombres reales en PostgreSQL y tests. Revisar otras referencias a estos tipos en SQL, reportes y código.

**Crear `analysis_image_documents`:**

| Columna | Tipo | Regla |
|---|---|---|
| `analysis_id` | UUID | PK y FK a `analyses(analysis_id)` con `ON DELETE CASCADE` |
| `content` | BYTEA | NOT NULL; **imagen normalizada**, no original |
| `media_type` | VARCHAR(100) | `image/jpeg` o `image/png` |
| `size_bytes` | BIGINT | NOT NULL, positivo e igual a `octet_length(content)` |
| `sha256` | VARCHAR(64) | SHA-256 de bytes **almacenados** |
| `original_sha256` | VARCHAR(64) | SHA-256 de bytes originales recibidos |
| `original_size_bytes` | BIGINT | Tamaño original, positivo |
| `width` | INTEGER | > 0 |
| `height` | INTEGER | > 0 |
| `normalization_version` | VARCHAR(32) | Identificador de versión del proceso de normalización |
| `created_at` | TIMESTAMPTZ | NOT NULL |

Checks de integridad para MIME, tamaño real, hashes hexadecimales minúsculos (64), dimensiones positivas y tamaños. Índice en `created_at` si se mantiene para limpieza y observabilidad. No almacenar EXIF ni nombre original en columnas auxiliares.

### 6.3 `analysis_inputs.source_metadata`

Conservar `original_text` y `processed_text` **solo para la descripción opcional** (mismo significado que texto, normalizada en `processed_text`); `null` cuando no hay contexto. Usar `source_metadata` JSONB para metadatos seguros: `mediaType`, `sizeBytes`, `sha256` **de imagen almacenada**, `originalMediaType`, `originalSizeBytes`, `originalSha256`, `width`, `height`, `normalizationVersion`. No incluir bytes, base64 ni EXIF.

### 6.4 Persistencia Java

- Añadir `AnalysisImageDocument` y `AnalysisImageDocumentRepository` propios, sin renombrar `AnalysisPdfDocument` ni su tabla.
- Añadir payload inmutable con copias defensivas del `byte[]`, análogo a `PdfDocumentPayload`.
- Ajustar `AnalysisCreationPersistenceService` y `AnalysisAdmissionService.confirm(...)` mediante una solución tipada mínima (overload o payload de archivos con variantes explícitas), manteniendo los usos y firmas actuales de TEXT/PDF/AUDIO. Evitar multiplicar grandes bloques de lógica transaccional.
- Invariante: `PDF` requiere exactamente un PDF y **ninguna imagen**; `IMAGE` requiere exactamente una imagen y **ningún PDF**; `TEXT/AUDIO` no requieren documentos binarios persistidos. Fallar en transacción ante cualquier incongruencia.

## 7. Worker y compatibilidad con el proveedor

- Sustituir el `if (inputType != PDF)` de `AnalysisAttemptService.prepareInput()` por un despacho explícito y exhaustivo para `TEXT`, `AUDIO`, `PDF`, `IMAGE` (no fallback implícito).
- En Fase 1 preparar las interfaces y verificaciones para IMAGE: documento existente, tamaño, MIME, SHA-256 y metadata concordante, `AiAttachment(image/jpeg|image/png, bytesNormalizados)`, además de descripción opcional.
- **No seleccionar un prompt visual inexistente ni llamar a Gemini con una imagen aún no admitida por el provider.** Fase 2 incorpora el prompt versionado y habilita `GeminiGenerativeAiProvider.supportsAttachment(...)` para JPEG/PNG. Mientras tanto, cualquier `IMAGE` creada artificialmente en pruebas o existente por error debe recibir un fallo **controlado** sin invocación al LLM y sin pasar al flujo de texto.
- Incorporar `IMAGE_DOCUMENT_UNAVAILABLE` (o denominación técnica equivalente) al manejo de fallos y un mensaje público neutro para documento faltante o con SHA no coincidente; no filtrar información de persistencia a STANDARD.
- Mantener el contrato `analysis-result/3.0`, reportes y `AiInvocation` actuales. Cuando la funcionalidad quede completa, `request_parameters` deberá registrar `attachmentCount`, MIME, tamaño, SHA-256 y dimensiones, nunca contenido, base64 o EXIF.

## 8. Retención, seguridad y privacidad

- Definir `ANALYSIS_IMAGE_RETENTION=7d` y `ANALYSIS_IMAGE_CLEANUP_INTERVAL=1h` como **valores técnicos iniciales de DEV/QA**, no como política institucional final. Exponerlos como `app.analysis.image.retention` y `.cleanup-interval`.
- Servicio de limpieza independiente o reutilización tipada del patrón `AnalysisPdfRetentionService`, limitado a `analysis_image_documents` con análisis terminales `COMPLETED/FAILED`, usando `analyses.updated_at` como referencia. Nunca borrar documentos en `RECEIVED`, `PREPROCESSING` o `ANALYZING`.
- No exponer endpoints públicos para recuperar el binario, ni incluir imágenes en resultados, logs, respuestas de error o estadísticas de ADMIN.
- No introducir credenciales nuevas ni cambiar `compose.gemini.yml` en Fase 1.
- Establecer seguimiento explícito para política institucional de imágenes, contenido potencialmente sensible, seguridad de backups y cifrado en reposo.

## 9. Errores y estados de HTTP

| HTTP | Código previsto | Situación |
|---|---|---|
| 202 | — | Admitido con puerto de normalización y proveedor habilitados (solo dobles de prueba en Fase 1) |
| 400 | `INVALID_IDEMPOTENCY_KEY` | Clave UUID v4 inválida, de acuerdo con configuración |
| 401/403 | Existentes | Sesión/Bearer inválidos o CSRF de STANDARD |
| 409 | `CONSENT_REQUIRED` o `IDEMPOTENCY_KEY_CONFLICT` | Consentimiento/uso de clave según reglas actuales |
| 413 | `IMAGE_TOO_LARGE` | Más de 5 MiB originales o normalizados |
| 415 | `UNSUPPORTED_IMAGE_MEDIA_TYPE` | MIME o formato no permitido |
| 422 | `INVALID_IMAGE` | Imagen vacía, firma inconsistente, corrupta o no decodificable |
| 422 | `IMAGE_DIMENSION_LIMIT_EXCEEDED` | Más de 20 MP o dimensiones inválidas |
| 422 | `INVALID_IMAGE_DESCRIPTION` | Descripción opcional superior a 20 000 caracteres |
| 429 | `ANALYSIS_QUOTA_EXCEEDED` | Misma cuota general STANDARD |
| 503 | `IMAGE_ANALYSIS_UNAVAILABLE` | Fase 1 inactiva, normalizador/proveedor no disponibles |
| 503 | `PREPROCESSING_SERVICE_UNAVAILABLE` | Error temporal del servicio interno una vez implementado |

Mantener códigos existentes para idempotencia en curso (`409`) y capacidad (503), `Retry-After`, y las reglas actuales de CSRF y acceso. Evitar retornar stack traces, descripciones del archivo o rutas del servidor.

## 10. Configuración propuesta

En `backend/src/main/resources/application.yml` / `AnalysisProperties`:

```yaml
app:
  analysis:
    image:
      enabled: ${ANALYSIS_IMAGE_ENABLED:false}
      max-file-size-bytes: ${ANALYSIS_IMAGE_MAX_FILE_SIZE_BYTES:5242880}
      max-pixels: ${ANALYSIS_IMAGE_MAX_PIXELS:20000000}
      retention: ${ANALYSIS_IMAGE_RETENTION:7d}
      cleanup-interval: ${ANALYSIS_IMAGE_CLEANUP_INTERVAL:1h}
```

Estos defaults se orientan a QA y deben documentarse. El límite de Spring multipart actual ya supera 5 MiB; verificar que un ajuste futuro no lo haga menor. No cambiar automáticamente `.env`, Docker Compose ni proveedor activo.

## 11. Pruebas de aceptación obligatorias de Fase 1 (sin LIVE)

1. **Migración:** base nueva y base ya migrada a V15 aplican la nueva V16; constraints aceptan IMAGE y siguen aceptando los tres tipos históricos; valores distintos son rechazados.
2. **Entidad/repositorio:** round-trip de `BYTEA`, MIME, tamaños, dimensiones y SHA, más tests de constraints DB.
3. **Acceso:** sesión STANDARD, CSRF, consentimiento, y ADMIN Bearer equivalentes al PDF; sin acceso cruzado entre usuarios/sesiones.
4. **Bandera apagada:** `POST /analyses/image` responde `503 IMAGE_ANALYSIS_UNAVAILABLE`, sin escritura en `analyses`, `analysis_admissions`, `analysis_idempotency_keys` ni imágenes.
5. **Validación Java:** JPEG/PNG válidos en firma; MIME falsificado; archivo vacío; archivo mayor a 5 MiB; descripción vacía, solo blancos, 1 carácter y 20 001 caracteres; comportamiento de Spring multipart.
6. **Normalizador falso:** éxito con imagen normalizada JPEG/PNG de parámetros válidos; error de decodificación; demasiados píxeles; tamaño normalizado excedido; validación defensiva de salida, sin guardar basura.
7. **Idempotencia:** payload idéntico + clave idéntica retorna mismo `analysisId`; bytes o descripción cambiados con misma clave devuelve conflicto; diferencias de filename no alteran fingerprint; sin duplicación de `BYTEA`; no se cobra cuota dos veces por replay.
8. **Transacción:** fallos en guardar imagen, confirmar admisión o idempotencia revierten los cambios; liberación de reservas y claims.
9. **Worker:** `IMAGE` jamás activa rama textual; sin prompt/soporte multimodal se rechaza de forma controlada; después de preparar rutas para Fase 2 verifica integridad SHA y tamaño en tests con fake.
10. **Retención:** limpia solo IMAGE de análisis terminales después de la ventana; conserva pendientes y todos los PDF.
11. **Regresión:** ejecutan tests backend completos y los flujos existentes de texto/PDF/audio sin alteraciones; mantener CI frontend/preprocessing vigentes, aunque sus códigos no cambien en Fase 1.
12. **Seguridad:** ningún binario/base64/nombre local/EXIF llega a logs, invocaciones, errores ni resultado público.

**Criterio de cierre:** `./mvnw clean test` verde, test de migración sobre PostgreSQL real o Testcontainers según infraestructura disponible, contratos HTTP verificados, migraciones previas intactas, documentación actualizada y bandera desactivada por defecto. No requerir inferencia de pago ni pruebas con credenciales reales.

## 12. Entregables y restricciones de implementación

- Migración nueva, entidad y repository de imágenes, endpoint y DTO/servicio, propiedades, puerto para preprocessing, control de worker, cleanup, errores y pruebas.
- Documentación de contrato API y notas de riesgos/decisiones técnicas.
- Lista de archivos modificados, pruebas ejecutadas, resultados y pendientes explícitos de la Fase 2.
- Sin OCR, sin Gemini LIVE, sin edición del prompt PDF/texto actual y sin modificación de `analysis-result/3.0`.
- Sin tocar migraciones históricas, sin archivos de credenciales, sin commit, push, PR, merge o despliegue sin autorización explícita.
- Si la fase 1 queda en una rama que no debe desplegarse aún, mantener flag desactivado y documentar el acoplamiento con la Fase 2.

## 13. Decisiones para mantener consistencia entre fases

- Fase 2 implementa el contrato `ImagePreparationPort` contra Python, adapta Gemini (`image/jpeg`, `image/png`) y crea un prompt **IMAGE** versionado; no se utiliza `v0.5` literalmente.
- Fase 3 agrega selección, vista previa y contexto opcional al frontend y la ruta `createImageAnalysis`.
- Fase 4 valida un conjunto de fotos, bocetos, diagramas, logos y errores con inferencia real autorizada.
- Fase 5 aplica la migración mediante Flyway después de backup y despliega nuevas imágenes de `app` y `preprocessing`; mantiene `compose.gemini.yml` para ADC.
