# Dominio de análisis — IDENTIPAT-IA

**Estado:** diseño F1.0 materializado en F1.1–F1.6
**Versión:** 1.5
**Última actualización:** 22 de noviembre de 2026
**Alcance:** modelo vigente de sesión, consentimiento, análisis de texto/PDF/audio, invocaciones de IA y resultado canónico.

## 1. Objetivo

Definir un núcleo único, durable y trazable para las consultas de propiedad intelectual realizadas por usuarios `STANDARD` mediante sesión temporal y por usuarios `ADMIN` autenticados mediante JWT.

El dominio debe explicar:

- cómo se mantiene una experiencia temporal sin convertirla en autenticación;
- cómo se registra y verifica el consentimiento;
- cómo una consulta conserva su entrada y lifecycle;
- cómo se diferencian los reintentos técnicos del análisis funcional;
- cómo se valida y persiste un único resultado canónico;
- cómo se recupera el trabajo después de fallos o reinicios;
- cómo PDF y audio podrán reutilizar el mismo núcleo.

F1.0 produjo el diseño conceptual. F1.1 materializó sesión y consentimiento; F1.2, la abstracción de IA generativa; y F1.3, el análisis de texto asíncrono y durable. Este documento describe el estado implementado y separa explícitamente las decisiones pendientes.

## 2. Decisiones confirmadas y límites

- Java/Spring Boot es dueño de sesión, consentimiento, análisis, persistencia, resultado e inferencia generativa.
- Angular consume los contratos Java y no accede directamente a PostgreSQL, Python ni al proveedor LLM.
- Python extrae técnicamente la capa de texto de PDF y transcribe audio localmente; no ejecuta el diagnóstico.
- `ADMIN` es el único acceso autenticado mediante credenciales y JWT.
- `STANDARD` no recibe JWT, no utiliza contraseña y no tiene perfil ni historial visible.
- DNI/CE identifica o deduplica un registro; no autentica ni verifica la identidad real de quien opera el navegador.
- La sesión de análisis es una capacidad temporal revocable y exclusiva de registros `STANDARD` activos. Nunca concede privilegios ADMIN.
- El motor funcional es IA generativa; no existe un pipeline paralelo de NLP, embeddings, clasificadores o ML clásico.
- OpenAI y Gemini/Vertex AI son adapters alternativos de `GenerativeAiProvider`; solo uno está activo por instancia.
- La información funcional y técnica se conserva ampliamente durante el desarrollo para trazabilidad y evaluación.
- La persistencia interna no habilita un historial visible para `STANDARD` ni fija la política productiva de retención.
- Consentimiento y disclaimer son artefactos distintos. El consentimiento habilita el tratamiento y uso; el disclaimer institucional acompañará el resultado en F1.7.

## 3. Modelo del dominio vigente

```mermaid
erDiagram
    USERS ||--o{ STANDARD_SESSIONS : "tiene"
    USERS ||--o{ USER_TERMS_ACCEPTANCES : "acepta"
    STANDARD_SESSIONS ||--o{ ANALYSES : "contextualiza"
    USERS ||--o{ ANALYSES : "realiza"
    USER_TERMS_ACCEPTANCES ||--o{ ANALYSES : "habilita"
    ANALYSES ||--|| ANALYSIS_INPUTS : "contiene"
    ANALYSES ||--o{ AI_INVOCATIONS : "intenta"
    ANALYSES ||--o| ANALYSIS_RESULTS : "produce"

    USERS {
        bigint user_id PK
        varchar user_type
        varchar status
    }
    STANDARD_SESSIONS {
        uuid session_id PK
        bigint user_id FK
        bytea token_hash UK
        varchar status
        timestamptz expires_at
        timestamptz absolute_expires_at
    }
    USER_TERMS_ACCEPTANCES {
        uuid acceptance_id PK
        bigint user_id FK
        char accepted_content_sha256 FK
        timestamptz accepted_at
        varchar source
    }
    ANALYSES {
        uuid analysis_id PK
        bigint user_id FK
        uuid session_id FK
        uuid terms_acceptance_id FK
        varchar input_type
        varchar status
        timestamptz next_attempt_at
        varchar lease_owner
        timestamptz lease_until
    }
    ANALYSIS_INPUTS {
        uuid analysis_id PK,FK
        text original_text
        text processed_text
        jsonb source_metadata
    }
    AI_INVOCATIONS {
        uuid invocation_id PK
        uuid analysis_id FK
        int attempt_number
        varchar provider
        varchar model
        varchar status
    }
    ANALYSIS_RESULTS {
        uuid analysis_id PK,FK
        varchar schema_version
        jsonb result_json
    }
```

`users` conserva su PK `BIGINT`. Las entidades nuevas usan UUID generados por Java, salvo las relaciones 1:1 que reutilizan `analysis_id` como PK/FK. Los UUID no son credenciales ni sustituyen el token opaco de sesión.

El agregado funcional principal es `Analysis`:

```text
Analysis
├── AnalysisInput              1:1
├── AiInvocation              1:N
└── AnalysisResult            0..1
```

El contexto de autorización es mutuamente excluyente: para STANDARD lo forman sesión, usuario y evento de consentimiento; para ADMIN lo forma el usuario activo resuelto exclusivamente desde el JWT.

## 4. Sesión temporal de análisis

### 4.1 Modelo implementado

Una sesión se representa mediante `StandardSession` y la tabla `standard_sessions`, con `session_id UUID` como PK interna.

El navegador no recibe el UUID. Recibe un token opaco aleatorio de 256 bits, codificado Base64URL y creado con un generador criptográficamente seguro. El backend conserva únicamente:

```text
HMAC-SHA-256(token, pepper de configuración)
```

en `token_hash`. El token en claro no se persiste ni debe aparecer en logs.

La separación cumple dos propósitos:

- `session_id` identifica relaciones internas;
- el token de alta entropía funciona como capacidad presentada por el navegador.

Conocer un UUID no permite utilizar una sesión.

### 4.2 Transporte

La sesión se transporta mediante una cookie propia, no mediante un token administrado por JavaScript.

| Atributo | Decisión vigente |
|---|---|
| `HttpOnly` | Siempre. Angular no lee el token. |
| `Secure` | Obligatorio en PROD; desactivable únicamente para HTTP local de DEV. |
| `SameSite` | `Lax`. |
| `Path` | `/`, para que la cookie acompañe las solicitudes a la API publicada desde la raíz. |
| Duración | Coherente con el TTL configurado del servidor. |

`SameSite` y CORS no sustituyen CSRF. Las mutaciones de sesión implementadas utilizan `CookieCsrfTokenRepository`, cookie `XSRF-TOKEN`, header `X-XSRF-TOKEN` y el patrón SPA de Spring Security 6.2.

### 4.3 Lifecycle

Estados persistidos:

```text
ACTIVE → EXPIRED
ACTIVE → CLOSED
```

La sesión aplica dos límites:

- TTL de inactividad, renovado con actividad válida sin superar el límite absoluto;
- TTL absoluto, que nunca se amplía.

También puede cerrarse al detectar un usuario inactivo o una finalización explícita. `closed_at` y `close_reason` conservan la causa cuando corresponde.

La sesión no se convierte en JWT, no concede privilegios ADMIN y no permite recuperar sesiones anteriores desde la interfaz. Un ADMIN no puede crearla por DNI/CE; cualquier sesión ADMIN histórica deja de resolverse sin necesidad de borrarla físicamente.

### 4.4 Invariantes físicas

La migración V2 garantiza:

- `token_hash` único;
- par `(session_id, user_id)` único para FKs compuestas;
- `expires_at > created_at`;
- `absolute_expires_at > created_at`;
- `expires_at <= absolute_expires_at`;
- estado limitado a `ACTIVE`, `EXPIRED` o `CLOSED`.

Las reglas adicionales —que el usuario sea `STANDARD` y esté activo— se aplican en el servicio y en cada resolución de la cookie.

## 5. Aceptación legal persistente

F1.1B sustituye el modelo activo por `UserTermsAcceptance`, vinculado al usuario y al hash legal vigente. `ConsentEvent`/`consent_events` permanece únicamente para lectura de análisis legacy.

Campos relevantes:

| Campo | Propósito |
|---|---|
| `acceptance_id` | UUID de la evidencia. |
| `user_id` | Usuario STANDARD que aceptó. |
| `accepted_content_sha256` | SHA-256 canónico del contenido saneado. |
| `source` | Canal o fuente controlada. |
| `accepted_at` | Instante original de aceptación. |

La tabla impide duplicados dentro de una misma vigencia mediante `UNIQUE(user_id, accepted_content_sha256, accepted_document_updated_at)` y permite una FK compuesta desde Analysis mediante `UNIQUE(acceptance_id, user_id)`.

Antes de admitir un análisis STANDARD, el backend verifica la aceptación para el usuario, hash y momento efectivo vigentes. El modo ADMIN JWT no crea ni requiere aceptación STANDARD.

El `Analysis` STANDARD nuevo conserva `terms_acceptance_id`; en un análisis ADMIN es nulo. `consent_event_id` solo identifica evidencia pre-F1.1B.

La evidencia no prueba la identidad real de quien opera el navegador. Permanece pendiente la confirmación funcional/legal sobre si el consentimiento debe obtenerse antes de persistir los datos personales del registro inicial.

## 6. Analysis como consulta funcional

`Analysis` representa una consulta funcional, no una llamada individual al proveedor.

Una regeneración solicitada explícitamente crea una nueva `Analysis`. Los reintentos automáticos, timeouts y respuestas inválidas del proveedor permanecen dentro de la misma consulta como varias `AiInvocation`.

### 6.1 Campos implementados

| Campo | Uso |
|---|---|
| `analysis_id` | UUID público del análisis. |
| `user_id` | Usuario propietario, siempre obligatorio. |
| `session_id` | Sesión propietaria para STANDARD; `NULL` para ADMIN JWT. |
| `terms_acceptance_id` | Evidencia STANDARD nueva; `NULL` para ADMIN JWT. |
| `consent_event_id` | Evidencia STANDARD legacy; nunca se escribe para análisis nuevos. |
| `input_type` | `TEXT`, `PDF` o `AUDIO`. |
| `status` | Lifecycle funcional. |
| `created_at` | Recepción persistida. |
| `started_at` | Primer inicio de procesamiento. |
| `completed_at` | Éxito terminal. |
| `failed_at` | Fallo terminal. |
| `updated_at` | Última mutación relevante. |
| `failure_code`, `failure_message` | Fallo funcional saneado. |
| `next_attempt_at` | Instante desde el cual puede reintentarse. |
| `lease_owner`, `lease_until` | Propiedad temporal del trabajo. |

La migración V9 reemplaza el invariante activo: STANDARD nuevo usa sesión + aceptación, ADMIN no usa ninguna y STANDARD legacy conserva sesión + evento. Nunca pueden coexistir ambas evidencias.

### 6.2 Integridad de contexto

V3 utiliza FKs compuestas para garantizar que un análisis STANDARD no pueda combinar accidentalmente:

- un usuario con la sesión de otro usuario;
- una sesión con un evento de consentimiento ajeno;
- un usuario con evidencia perteneciente a otro contexto.

```text
(session_id, user_id)
    → standard_sessions

(terms_acceptance_id, user_id)
    → user_terms_acceptances
```

La semántica resultante es:

```text
session_id + terms_acceptance_id presentes → STANDARD_SESSION nuevo
session_id + consent_event_id presentes    → STANDARD_SESSION legacy
sin sesión ni evidencias                    → ADMIN_JWT
```

La consulta STANDARD usa `analysis_id + session_id`; la ADMIN usa `analysis_id + user_id + session_id IS NULL`. Así, ninguno de los actores puede atravesar el contexto del otro y todo acceso ajeno responde `404`.

## 7. Datos de entrada

`analysis_inputs` es una tabla 1:1 con `analyses`, usando `analysis_id` como PK/FK.

Separarla mantiene liviana la fila operativa del análisis, evita arrastrar contenido voluminoso durante claims y permite incorporar tres tipos de entrada sin rediseñar el agregado.

| Campo | Uso |
|---|---|
| `analysis_id` | PK/FK del análisis. |
| `original_text` | Texto exactamente recibido para `TEXT`. |
| `processed_text` | Texto normalizado que se envía al proveedor. |
| `source_metadata` | Objeto JSONB con metadata técnica evolutiva. |
| `created_at` | Persistencia de la entrada. |
| `processed_at` | Disponibilidad del texto procesado. |

`source_metadata` debe ser un objeto JSON. No debe usarse como contenedor indiscriminado de información sensible.

Para `TEXT`, se conserva el original y se diferencia del texto técnicamente normalizado. Para `PDF`,
`original_text` y `processed_text` quedan nulos: el worker usa el PDF original multimodal almacenado
en `analysis_pdf_documents`, una tabla 1:1 durable separada para no cargar el binario durante claims.
`source_metadata` guarda únicamente `mediaType`, `sizeBytes`, `pageCount`, `hasTextLayer`,
`characterCount`, `extractionMethod` y SHA-256; no guarda filename, bytes ni base64. Para `AUDIO`,
`original_text` es la transcripción y `processed_text` su normalización;
metadata conserva `mediaType`, `sizeBytes`, `durationSeconds`, `characterCount`, `language`,
`transcriptionMethod`, `model` y SHA-256. No se guardan audio, filename, rutas ni segmentos.

## 8. Invocaciones de IA

`AiInvocation` representa cada intento técnico contra un proveedor. Se separa de `Analysis` porque una consulta puede requerir múltiples intentos antes de producir un resultado válido o fallar definitivamente.

### 8.1 Campos implementados

| Grupo | Campos |
|---|---|
| Identidad | `invocation_id`, `analysis_id`, `attempt_number` |
| Estado | `status`, `retryable`, `created_at`, `completed_at` |
| Proveedor | `provider`, `model`, `provider_request_id` |
| Prompt | `prompt_id`, `prompt_version`, `template_hash`, `rendered_hash`, `rendered_prompt_snapshot` |
| Schema | `output_schema_id`, `output_schema_version` |
| Request | `request_parameters` |
| Respuesta | `raw_provider_response`, `structured_provider_response` |
| Uso | `input_tokens`, `output_tokens`, `total_tokens`, `token_usage` |
| Operación | `latency_ms`, `finish_reason` |
| Error | `error_code`, `error_message` |

`attempt_number` es positivo y único por análisis. Los hashes de template y prompt renderizado deben ser SHA-256 hexadecimales de 64 caracteres. Los conteos de tokens y la latencia no pueden ser negativos.

### 8.2 Estados

```text
STARTED
├── SUCCEEDED
├── FAILED
├── TIMED_OUT
├── INVALID_RESPONSE
└── ABANDONED
```

`ABANDONED` conserva la evidencia de un intento iniciado cuyo worker perdió el lease o desapareció antes de registrar una conclusión confiable.

Los códigos y mensajes de error deben estar saneados. No contienen stack traces, secretos, cookies ni payloads sin control.

### 8.3 Proveedor vigente

Los adapters implementados son OpenAI y Gemini/Vertex AI. El dominio conserva `provider` y `model`
como campos agnósticos; la selección ocurre al arrancar y no rediseña `Analysis` ni `AiInvocation`.

Las clases de ambos SDK permanecen dentro del boundary de su adapter y no atraviesan hacia el dominio.

### 8.4 Prompts, schemas y reproducibilidad

Cada invocación conserva:

- identificador y versión lógica del prompt;
- hash de la plantilla;
- hash y snapshot exacto del prompt renderizado;
- identificador y versión del schema esperado;
- parámetros de solicitud;
- proveedor y modelo efectivos.

Esto permite responder qué contrato y contenido exactos produjeron una salida histórica. Es reproducibilidad razonable, no determinismo: el proveedor o el modelo externo pueden cambiar con el tiempo.

El snapshot puede contener la descripción confidencial de una invención. Por ello es dato de dominio con acceso restringido, no contenido para logs ordinarios. Su conservación productiva debe revisarse en F2.1.

### 8.5 Respuestas `incomplete` o inválidas

Si el proveedor devuelve contenido que no cumple el contrato, la invocación termina como `INVALID_RESPONSE` y no genera `AnalysisResult`.

La implementación debe evolucionar para conservar toda metadata técnica segura disponible —modelo, usage, latencia, finish reason, detalles de respuesta incompleta y request ID— incluso cuando falle la extracción o validación del contenido.

## 9. Resultado canónico

`AnalysisResult` es el resultado funcional que Java valida y acepta. Se diferencia de:

- la respuesta cruda del proveedor;
- la interpretación estructurada previa a validación;
- cualquier intento técnico fallido.

`analysis_results` mantiene una relación 1:1 opcional con `analyses` mediante `analysis_id` como PK/FK.

| Campo | Uso |
|---|---|
| `analysis_id` | PK/FK del análisis completado. |
| `schema_version` | Versión lógica del contrato. |
| `result_json` | Objeto JSONB validado. |
| `created_at` | Instante de aceptación. |

Solo puede existir un resultado canónico por análisis. Una vez completado, no se sobrescribe para simular una regeneración; una nueva solicitud crea otra `Analysis`.

### 9.1 Envelopes versionados

```text
AnalysisResult
├── schemaVersion
├── summary
├── protectionOptions[]
│   ├── type
│   ├── applicability
│   ├── protectedSubjectMatter
│   ├── rationale
│   └── legalBasis[]
├── patentScreening
│   ├── applicable
│   ├── article15
│   └── article20
├── geneticResourceAccess
│   ├── assessment
│   ├── rationale
│   └── missingInformation[]
├── observations[]
└── warnings[]
```

Este envelope corresponde a `analysis-result/2.0`. `protectionOptions[].type` admite exactamente:

- `INVENTION_PATENT`;
- `UTILITY_MODEL`;
- `INDUSTRIAL_DESIGN`;
- `COPYRIGHT`;
- `DISTINCTIVE_SIGN`;
- `PLANT_BREEDER_CERTIFICATE`;
- `TRADE_SECRET`.

`applicability` utiliza `LIKELY`, `POSSIBLE` o `UNLIKELY`, sin porcentaje ni score. Las modalidades pueden coexistir y no se repiten. El screening de patentes solo detecta coincidencias potenciales con los artículos 15 y 20 de la Decisión 486; la alerta de recursos genéticos se modela por separado.

El tipo histórico `AnalysisResultV1` conserva el envelope `analysis-result/1.0`, incluido `patentabilityAssessment` y `OTHER`, exclusivamente para recuperar resultados existentes.

`warnings[]` contiene advertencias derivadas de la entrada o del diagnóstico; no contiene por defecto el disclaimer institucional.

### 9.2 Versionado y despacho de lectura

Los análisis nuevos usan `analysis-result/3.0`; `schema_version` y `schemaVersion` deben coincidir. Un
lector versionado selecciona `AnalysisResultV1`, `AnalysisResultV2` o `AnalysisResultV3` y rechaza
versiones desconocidas. V3 reutiliza `ProtectionOption`, `PatentScreening` y `GeneticResourceAccess`
de V2, y agrega el objeto obligatorio `traditionalKnowledgeAccess` sin modificar las siete modalidades.

No se reescriben resultados 1.0 ni se añade una migración Flyway: V3 ya proporciona la columna de versión y el JSONB necesarios. Prompt/schema reales siguen registrados por cada `AiInvocation`.

F1.4 no realiza un examen completo de patentabilidad o registrabilidad. Queda prohibido evaluar positiva o negativamente novedad, nivel inventivo, aplicación industrial y ventaja técnica frente al estado de la técnica.

## 10. Lifecycle de Analysis

```mermaid
stateDiagram-v2
    [*] --> RECEIVED: entrada aceptada
    RECEIVED --> ANALYZING: texto disponible
    RECEIVED --> PREPROCESSING: reservado; no usado por TEXT/PDF/AUDIO actuales
    PREPROCESSING --> ANALYZING: texto utilizable
    PREPROCESSING --> FAILED: fallo terminal
    ANALYZING --> ANALYZING: retry programado
    ANALYZING --> COMPLETED: resultado validado
    ANALYZING --> FAILED: error no recuperable o intentos agotados
    COMPLETED --> [*]
    FAILED --> [*]
```

`COMPLETED` y `FAILED` son terminales.

Para TEXT, PDF y AUDIO, `PREPROCESSING` se omite: PDF/audio se convierten a texto antes de crear el
análisis. Un retry no reinicia la consulta ni crea otra `Analysis`; crea la siguiente `AiInvocation`
y mantiene el lifecycle funcional.

### 10.1 Timestamps

- `created_at`: entrada aceptada y persistida;
- `started_at`: primer inicio real del procesamiento;
- `updated_at`: última transición o actualización operativa;
- `completed_at`: obligatorio para `COMPLETED`;
- `failed_at`: obligatorio para `FAILED`.

### 10.2 Errores por nivel

| Nivel | Ejemplos | Persistencia |
|---|---|---|
| `Analysis` funcional | entrada no procesable, proveedor agotado, timeout definitivo, respuesta definitivamente inválida, error interno | `failure_code`, mensaje saneado y timestamp terminal |
| `AiInvocation` técnico | timeout individual, error de red, respuesta inválida, worker abandonado, error retryable | estado, código, mensaje, retryable, latencia y metadata disponible |

Una validación HTTP elemental puede responder `400` sin crear una `Analysis`. Si la entrada ya fue aceptada y persistida pero luego resulta no procesable, la consulta pasa a `FAILED` con un código funcional controlado.

## 11. Procesamiento asíncrono y recuperación

### 11.1 Contrato HTTP

`POST /analyses/text`:

1. resuelve sesión STANDARD con CSRF/consentimiento o ADMIN JWT, y valida longitud;
2. persiste `Analysis(RECEIVED)` y `AnalysisInput(TEXT)`;
3. responde `202 Accepted` con el identificador.

`GET /analyses/{analysisId}`:

- resuelve la sesión STANDARD;
- verifica que el análisis pertenezca a esa sesión;
- devuelve estado, error público o resultado;
- no expone prompts, respuestas crudas ni metadata interna del proveedor.

### 11.2 Claim y lease

PostgreSQL es la fuente de verdad del trabajo asíncrono. El worker reclama filas mediante:

```sql
FOR UPDATE SKIP LOCKED
```

y registra `lease_owner` y `lease_until`.

El índice parcial `idx_analyses_claim` optimiza las consultas de claim sobre análisis `RECEIVED` o `ANALYZING` usando `next_attempt_at`, `lease_until` y `created_at`.

La llamada al proveedor nunca mantiene una transacción de base de datos abierta:

```text
TX 1: claim + lease
COMMIT

TX 2: AiInvocation STARTED
COMMIT

sin transacción DB: llamada al proveedor

TX 3: cerrar invocación + resultado + estado terminal
COMMIT
```

### 11.3 Retry

Un fallo retryable:

- cierra la invocación técnica con su evidencia;
- calcula y persiste `next_attempt_at`;
- libera el lease;
- no bloquea threads con `sleep`;
- permite que el poller retome la consulta posteriormente.

Cuando se agota la política de intentos o el error no es recuperable, la `Analysis` pasa a `FAILED`.

### 11.4 Recuperación

Si un worker desaparece, el lease vence. Un worker posterior puede reclamar el análisis, marcar la invocación `STARTED` previa como `ABANDONED` y crear un nuevo intento.

La semántica es *at-least-once*. Por ello, antes de producción debe garantizarse:

```text
lease duration >= provider timeout + margen operativo
```

La configuración actual debe validarse también en startup para impedir una relación insegura.

Cerca del vencimiento existe una carrera residual porque la transición terminal no se arbitra todavía mediante una actualización condicionada por propietario y vigencia del lease. Debe evaluarse un `UPDATE ... WHERE lease_owner = ? AND lease_until > now()` o locking optimista equivalente.

## 12. Persistencia física vigente

PostgreSQL normaliza los datos usados para integridad, operación y consulta frecuente. JSONB se reserva para estructuras evolutivas o específicas del proveedor.

| Tabla | Propósito | Claves e invariantes principales | Fase |
|---|---|---|---|
| `standard_sessions` | Capacidad temporal STANDARD | PK UUID; token HMAC único; FK a usuario; expiraciones coherentes | F1.1 / V2 |
| `legal_document` / `legal_document_history` | Contenido vigente singleton e historial técnico por hash | Singleton DB; SHA-256 lowercase; snapshots inmutables | F1.1B / V9 |
| `user_terms_acceptances` | Aceptación persistente | Única por usuario+hash+momento efectivo; FK al usuario y snapshot | F1.1B / V9 |
| `consent_events` | Evidencia legacy sin uso nuevo | Conservada sin conversión automática | F1.1 / V2 |
| `analyses` | Consulta funcional y trabajo durable | PK UUID; contexto nuevo o legacy excluyente; lifecycle, retry y lease | F1.3 / V3; F1.1B / V9 |
| `analysis_inputs` | Entrada 1:1 | PK/FK `analysis_id`; textos y metadata JSONB objeto | F1.3 / V3 |
| `ai_invocations` | Intentos técnicos 1:N | PK UUID; intento único por análisis; hashes, estados y métricas controlados | F1.3 / V3 |
| `analysis_results` | Resultado canónico 0..1 | PK/FK `analysis_id`; schema y JSONB objeto | F1.3 / V3 |

### 12.1 Uso de JSONB

Se utiliza JSONB para:

- `source_metadata`;
- `request_parameters`;
- `raw_provider_response`;
- `structured_provider_response`;
- `token_usage`;
- `result_json`.

No se transforma toda la base en JSON. No deben crearse índices GIN sin una consulta concreta que los justifique.

### 12.2 Eliminación e integridad histórica

Las FKs no usan borrado en cascada desde `users`. Destruir al usuario eliminaría o invalidaría evidencia de sesiones, consentimientos, análisis e invocaciones.

La dirección funcional vigente es:

```text
usuario con evidencia histórica
→ desactivación lógica
→ conservación de trazabilidad
```

La anonimización de PII, derecho de eliminación, retención y condiciones excepcionales de borrado físico deben resolverse en F2.1. El endpoint ADMIN de eliminación necesitará adaptarse a esa política.

## 13. Trazabilidad, privacidad y logging

Para cada análisis debe ser posible reconstruir:

- usuario y sesión;
- aceptación legal (o evento legacy);
- entrada original y procesada;
- prompt y schema utilizados;
- proveedor y modelo;
- intentos, estados y errores;
- usage y latencia disponibles;
- resultado canónico aceptado.

La base de dominio no se sustituye por logs.

Los logs ordinarios no deben imprimir:

- DNI/CE;
- texto de entrada;
- prompts renderizados;
- respuestas crudas o resultados completos;
- cookie o token de sesión;
- hash del token;
- secretos o API keys.

Pueden registrar IDs correlacionables (`analysis_id`, `invocation_id`), estados, códigos de error y métricas seguras.

Las decisiones definitivas de cifrado, retención, minimización, anonimización, borrado y acceso administrativo deben cerrarse antes de producción. Mientras se utilice un proveedor externo, no deben procesarse casos reales confidenciales o reservados sin una política aprobada.

## 14. Matriz de decisiones

| Decisión | Selección vigente | Estado |
|---|---|---|
| Sesión temporal de análisis | Cookie `HttpOnly` con token opaco y estado server-side; exclusiva de STANDARD activo | Implementada F1.1 y restringida en F1.4C |
| Protección del token | HMAC-SHA-256 con pepper | Implementada F1.1 |
| TTL | Inactividad + límite absoluto configurables | Implementada F1.1 |
| Creación de sesión | `POST /standard-sessions` acepta solo STANDARD activo, separado del reconocimiento/registro | Implementada F1.1 y formalizada en F1.4C |
| Consentimiento | Aceptación persistente por usuario, hash y momento efectivo; rechazo no persistido | Implementada F1.1B backend |
| Vigencia del consentimiento | Coincidencia de usuario, SHA-256 canónico y `legal_document.updated_at` vigentes | Implementada F1.1B backend |
| CSRF STANDARD | Repositorio de cookie + header y handler SPA para `POST /analyses/**` sin Bearer | Implementada para TEXT/PDF/AUDIO |
| PK del dominio | UUID; resultado/input reutilizan `analysis_id` en 1:1 | Implementada V2/V3 |
| Analysis/Input | Un `Analysis` + `analysis_inputs` 1:1 | Implementada F1.3 |
| Invocaciones | `ai_invocations` 1:N | Implementada F1.3 |
| Resultado | `analysis_results` 0..1 con JSONB validado | Implementada F1.3 |
| Proveedor | `GenerativeAiProvider` + adapters OpenAI/Gemini | Implementada F1.2/F2-GEMINI-01 |
| Ejecución | Asíncrona durable en PostgreSQL, sin broker inicial | Implementada F1.3 |
| Concurrencia | `FOR UPDATE SKIP LOCKED` + lease | Implementada F1.3 |
| Retry | `next_attempt_at`, sin `sleep` bloqueante | Implementada F1.3 |
| Recuperación | Lease vencido + invocación `ABANDONED` | Implementada F1.3 |
| Endpoints | Rutas por tipo con núcleo interno común | TEXT, PDF y AUDIO implementados |
| Prompt | ID/versión + hashes + snapshot renderizado | Implementada F1.2–F1.4 |
| Respuesta cruda | JSONB por invocación | Implementada F1.3 |
| Tokens | Columnas normalizadas + JSONB de detalle | Implementada F1.3 |
| Archivos originales | PDF/audio no persistidos; política futura en F2.1 | Implementada F1.5/F1.6 |
| Usuario con evidencia | Desactivación lógica y conservación | Dirección vigente; política final F2.1 |

## 15. Decisiones pendientes

F1.4 cerró los criterios jurídicos explícitos, la representación de los artículos 15 y 20, las siete
modalidades, el versionado 1.0/2.0 y el golden set. La revisión cualitativa por especialistas sigue
siendo una actividad de aceptación, no una ampliación automática del alcance del modelo.

### F1.4C — Formalización del acceso ADMIN al análisis

Implementada. Un Bearer presente selecciona exclusivamente el modo ADMIN; debe ser un JWT válido cuyo subject resuelva a un ADMIN activo. Sin Bearer se selecciona el modo STANDARD con cookie, consentimiento y CSRF. Si coexisten Bearer válido y cookie, prevalece ADMIN; un Bearer inválido nunca hace fallback. El pipeline y el worker son comunes y procesan análisis ADMIN con ambos IDs de contexto nulos.

### F1.5 — PDF

Implementada con `application/pdf`, firma `%PDF-`, límites configurables de 10 MiB/50 páginas,
extracción síncrona `pypdf`, contrato Java ↔ Python estable, metadata mínima y el mismo pipeline IA.
Los documentos cifrados, corruptos o sin capa de texto suficiente se rechazan antes de crear el
análisis. No hay OCR ni persistencia del binario.

### F1.6 — Audio

Implementada con WebM, MPEG/MP3, MP4/M4A, WAV, OGG y FLAC; límites configurables de 20 MiB y
180 segundos; español; decodificación PyAV en memoria; y `faster-whisper base` local en CPU INT8.
El modelo tiene cache persistente y readiness independiente. La transcripción se valida y persiste
por el mismo `AnalysisCreationPersistenceService`; el audio no se conserva y el worker es común.
F2.0 evaluará calidad/modelo y F2.3 definirá el aprovisionamiento offline productivo.

### F1.7 — Presentación

- `ReportDisclaimer` versionado (`DRAFT`, `ACTIVE`, `RETIRED`) con auditoría SYSTEM/ADMIN;
- `AnalysisReportContext` uno-a-uno con `Analysis`, creado en la misma transacción terminal;
- reporte web JSON y PDF A4 bajo demanda desde `AnalysisResult`, sin persistir binarios;
- el contexto histórico impide que una activación posterior cambie reportes ya completados;
- disclaimer institucional controlado y versionado;
- visualización de resultados parciales o fallidos.

### F2 — Producción y gobierno

- retención, minimización, cifrado y anonimización;
- acceso administrativo;
- derecho de eliminación y borrado físico;
- rate limiting y protección anti-enumeración;
- validación startup de timeout/lease;
- fortalecimiento de la transición terminal;
- observabilidad y logging estructurado;
- límites de costo y degradación del proveedor;
- eventual broker externo si la escala lo justifica.

Estas decisiones no requieren reemplazar el núcleo `Analysis` + `AnalysisInput` + `AiInvocation` + `AnalysisResult`; deben evolucionarlo mediante contratos versionados e invariantes adicionales.
