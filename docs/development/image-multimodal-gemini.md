# Análisis multimodal de imágenes — Fase 2

La especificación aprobada íntegra está en [image-analysis-phase-2-spec.md](image-analysis-phase-2-spec.md). F2 conecta el puerto F1 con Python y prepara una imagen normalizada para Gemini. El endpoint público y `analysis-result/3.0` conservan sus contratos.

## Flujo y contrato privado

Con `ANALYSIS_IMAGE_ENABLED=true` únicamente en DEV aislado, Java admite una imagen JPEG/PNG de hasta 5 MiB, calcula el fingerprint sobre bytes originales y descripción normalizada, y solicita `POST /v1/image/normalize` a `PREPROCESSING_SERVICE_BASE_URL`. La solicitud es multipart con una sola parte `file` y nombre técnico fijo. Python devuelve binario `image/jpeg` o `image/png`, `X-Image-Width`, `X-Image-Height`, `X-Image-Normalization-Version: pillow-v1`, `Cache-Control: no-store` y `X-Content-Type-Options: nosniff`. Los errores son JSON `{code,message}` con códigos 413/415/422/503 aprobados. Java limita la lectura de la respuesta y vuelve a validar tamaño, firma, MIME, dimensiones y versión antes de persistir solo los bytes normalizados.

Python analiza multipart en memoria con un límite de bytes y una única parte `file`, sin usar el spool temporal de `UploadFile`. Usa Pillow 11.3.x, carga todos los píxeles, rechaza truncados, CRC PNG inválido, formatos no permitidos y archivos de varios fotogramas. Aplica orientación EXIF y recodifica sin EXIF, XMP, texto PNG, comentarios ni perfiles residuales. Conserva JPEG como JPEG y PNG como PNG; preserva la transparencia de RGBA/LA y `tRNS` en PNG de modos paleta, gris y RGB. Convierte perfiles ICC válidos a sRGB y rechaza CMYK sin perfil fiable. JPEG se graba con calidad 90 y subsampling 0; PNG con compresión 6. La recodificación puede alterar ligeramente valores JPEG por ser con pérdida. No redimensiona ni ejecuta OCR. La versión `pillow-v1` debe cambiar cuando cambien estas reglas o parámetros.

## Worker y proveedor

`HttpImagePreparationAdapter` es el único bean de `ImagePreparationPort`; `UnavailableImagePreparationAdapter` queda como clase de referencia sin registro automático. `available()` representa configuración de capacidad y no consulta `/health` por solicitud. El worker verifica documento y `source_metadata`, exige soporte MIME del proveedor, renderiza `intellectual-property-image-analysis/1.0` con descripción opcional y prepara exactamente un `AiAttachment`. Gemini coloca instrucciones de usuario antes de `Part.fromBytes`; conserva el JSON schema 3.0. `ai_invocations.request_parameters` registra solo cantidad, MIME, tamaño, SHA-256, dimensiones y versión. El snapshot textual del prompt conserva la descripción como en TEXT; no almacena binario ni base64.

## Configuración y operación DEV

`ANALYSIS_IMAGE_ENABLED=false` sigue siendo el default. Para una prueba interna aislada se requieren `IDENTIPAT_AI_ENABLED=true`, `IDENTIPAT_AI_PROVIDER=gemini`, Python accesible y una habilitación explícita de la bandera. No usar credenciales reales en tests automáticos; los tests de worker emplean proveedor falso.

| Variable | Default | Función |
|---|---:|---|
| `PREPROCESSING_IMAGE_TIMEOUT` | `30s` | lectura HTTP Java→Python |
| `PREPROCESSING_IMAGE_MAX_FILE_SIZE_BYTES` | `5242880` | entrada Python |
| `PREPROCESSING_IMAGE_MAX_PIXELS` | `20000000` | píxeles decodificados |
| `PREPROCESSING_IMAGE_MAX_OUTPUT_SIZE_BYTES` | `5242880` | salida Python |
| `ANALYSIS_IMAGE_MAX_FILE_SIZE_BYTES` | `5242880` | validación Java |
| `ANALYSIS_IMAGE_MAX_PIXELS` | `20000000` | validación Java |

El contenedor QA de preprocessing tiene 640 MiB y 0.50 CPU. Una medición aislada del normalizador a esos límites procesó una PNG sintética de 20 MP; los comandos, métricas y límites de esa prueba están en [image-analysis-phase2-final-audit.md](../reviews/image-analysis-phase2-final-audit.md). Aún se requieren mediciones de carga y memoria del servicio completo con el modelo de audio antes de cualquier activación. La concurrencia de normalización está limitada a una tarea por proceso y el cálculo se ejecuta fuera del event loop. Un pico de memoria puede superar la capacidad actual; no se aumentaron recursos ni se habilitó QA. La reversión operativa es poner `ANALYSIS_IMAGE_ENABLED=false`; no requiere cambiar migraciones históricas ni el esquema de resultado. Los análisis admitidos antes de apagarla conservan el ciclo durable existente.

Pendientes: smoke LIVE autorizado y conjunto semántico de imágenes sintéticas (F4), UI (F3), validación QA (F4) y despliegue (F5). Definir política institucional de retención y cifrado/backups antes de activar datos reales.
