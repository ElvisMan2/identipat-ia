# Contrato backend de imágenes — Fase 1

La implementación posterior de normalización y Gemini multimodal se documenta en
[Fase 2](../development/image-multimodal-gemini.md). Este documento conserva el
estado y las decisiones históricas de Fase 1.

Referencia aprobada y versionable: `docs/development/image-analysis-phase-1-spec.md` (copia íntegra del documento aprobado).

`POST /identipat-ia/analyses/image` recibe `multipart/form-data` con una parte `file` obligatoria y `description` opcional. Usa la misma resolución de acceso que texto/PDF/audio: STANDARD con sesión, CSRF y consentimiento; ADMIN con Bearer JWT. La respuesta aceptada usa `202`, `AnalysisCreatedResponse`, `Location` y `Retry-After`. `Idempotency-Key` conserva el contrato UUID v4 existente.

La ruta está cerrada por defecto mediante `ANALYSIS_IMAGE_ENABLED=false`. También responde `503 IMAGE_ANALYSIS_UNAVAILABLE` si el puerto de preparación o el proveedor multimodal no están disponibles. Esta comprobación ocurre antes de crear claim de idempotencia, reserva o análisis. El adaptador productivo de Fase 1 declara indisponibilidad; habilitar solo la bandera no abre la ruta.

Java acepta exclusivamente `image/jpeg` y `image/png`; exige firma compatible, archivo no vacío y máximo 5 242 880 bytes originales. La descripción se normaliza y admite hasta 20 000 code points. El puerto de preparación debe devolver bytes normalizados, MIME, dimensiones y versión. Java comprueba de nuevo firma, MIME, tamaño, dimensiones y el límite de 20 millones de píxeles. La inspección profunda, orientación EXIF y eliminación de metadatos corresponden a Fase 2.

`analysis_image_documents` guarda solo el binario normalizado. `analysis_inputs.source_metadata` contiene hashes y medidas técnicas; el input conserva la descripción opcional. La migración `V16` amplía los checks de tipos y agrega la tabla con FK 1:1. El fingerprint HMAC cubre MIME canónico, bytes originales y descripción normalizada. La limpieza usa `analyses.updated_at` para documentos terminales y no afecta PDFs.

El worker despacha IMAGE de forma explícita. Verifica presencia, tamaño, MIME, hash y metadatos del documento, y termina de forma controlada sin crear `AiInvocation` ni llamar al proveedor. En Fase 2 se incorporarán el adaptador Python, el prompt visual versionado y el soporte JPEG/PNG del proveedor. La UI Angular corresponde a Fase 3.

Los valores iniciales `7d` de retención y `1h` de intervalo son técnicos para DEV/QA; falta definir la política institucional de imágenes, tratamiento de contenido sensible, backups y cifrado en reposo antes de activar la modalidad. El límite multipart global existente (20 MiB por archivo y 21 MB por solicitud) supera el límite de imagen y no se alteró.
