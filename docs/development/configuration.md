# Configuración por ambientes

El backend requiere JDK 21 y usa los perfiles explícitos `dev`, `test` y `prod`. No hay un perfil activo global: selecciónalo con `SPRING_PROFILES_ACTIVE` desde el entorno, el IDE o el mecanismo de despliegue.

## Archivos y responsabilidades

- `application.yml`: nombre y contexto de la aplicación, driver/dialecto PostgreSQL, formato y zona horaria, recursos estáticos empaquetados y expiración JWT comunes.
- `application-dev.yml`: ejecución local en el puerto 8082, PostgreSQL en `localhost:5433`, ruta local opcional del build Angular, CORS para Angular local, credenciales/secreto conocidos exclusivamente de desarrollo, URL local del servicio de preprocesamiento y OpenAPI/Swagger habilitados.
- `application-test.yml`: configuración determinista de pruebas, secreto JWT exclusivo de test, URL dummy del servicio de preprocesamiento, políticas Flyway/JPA y OpenAPI/Swagger habilitados; el datasource lo aporta Testcontainers.
- `application-prod.yml`: conexión y secretos obligatorios desde el entorno, CORS explícito, URL obligatoria del servicio de preprocesamiento, `ddl-auto=validate` y OpenAPI/Swagger deshabilitados por defecto.

## Backend DEV en Windows

Para una máquina nueva, ejecuta primero `.\scripts\setup-dev-v18-ps51.ps1 -Plan` desde la raíz y luego el setup interactivo si el destino está libre. Los prerrequisitos, la custodia de claves y el smoke de alta están en el [runbook de primera instalación](../operations/F2-BD-01F-provisioning.md#primera-instalación-en-una-máquina-nueva).

Prepara la distribución del Wrapper y el repositorio de dependencias antes del setup offline. `MAVEN_USER_HOME` permite cambiar dónde se instala la distribución. Si necesitas mover también las dependencias y plugins, configura `<localRepository>` en tu `settings.xml`. El runbook incluye los comandos para preparar y comprobar las dos cachés.

Desde la raíz, ejecuta uno de estos comandos con la [instancia V18 y los insumos privados preparados](../operations/F2-BD-01F-provisioning.md#desarrollo-local-windows-con-v18-persistente).

```powershell
.\scripts\run-backend-dev-ps51.ps1
.\scripts\run-dev-hot-reload-ps51.ps1
```

El primero compila Angular e integra sus estáticos. El segundo usa el servidor de desarrollo de Angular y su proxy a Java. Ambos empaquetan el mismo backend y ejecutan el JAR Spring Boot con `dev` y `E_ISOLATED`, escuchando en loopback en 8082. Angular hot reload escucha en 4200.

El launcher usa una lista de variables funcionales de los consumidores reales. En esa lista, `.env` prevalece sobre el entorno heredado, incluidos valores vacíos. El parser admite `NOMBRE=valor`, conserva los signos de igualdad posteriores y retira un par exterior de comillas simples o dobles. Omite líneas vacías y comentarios completos. El destino, RuntimeGate, Flyway, SQL init, Hibernate y el flag de imagen se fijan en el proceso Java. La contraseña runtime se solicita en cada arranque. Maven, npm y Compose usan procesos separados. Compose recibe solo configuración de preprocesamiento y los parámetros necesarios para iniciar ese servicio.

## Activación manual

Desarrollo en Linux/macOS:

```bash
export SPRING_PROFILES_ACTIVE=dev
cd backend
./mvnw spring-boot:run
```

Las pruebas Spring declaran `@ActiveProfiles("test")`. Para una ejecución manual equivalente puede usarse `SPRING_PROFILES_ACTIVE=test`.

Producción requiere `SPRING_PROFILES_ACTIVE=prod` además de todas las variables obligatorias listadas abajo. No se activa producción automáticamente.

## Variables

| Variable | DEV | TEST | PROD | Propósito |
| --- | --- | --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | `dev` explícito | `test` mediante pruebas | `prod` obligatorio | Selección de perfil |
| `DB_URL` | Default JDBC a `localhost:5433` | No aplica; Testcontainers aporta una URL dinámica | Obligatoria | URL JDBC PostgreSQL |
| `DB_NAME` | `identipatdb`, usada si no se define `DB_URL` | No aplica | No se usa como sustituto de `DB_URL` | Nombre de base local |
| `DB_USER` | `identipat_dev_user` | No aplica; generado para el contenedor efímero | Obligatoria | Usuario PostgreSQL |
| `DB_PASSWORD` | `dev_password_123` | No aplica; generado para el contenedor efímero | Obligatoria | Password PostgreSQL |
| `JWT_SECRET` | Secreto conocido solo DEV | No se usa; hay un secreto fijo exclusivo de test | Obligatoria | Firma JWT; mínimo práctico de 32 bytes para el algoritmo actual |
| `JWT_EXPIRATION_MS` | `3600000` | `3600000` | `3600000` si no se reemplaza | Vigencia del JWT en milisegundos |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:4200` | `http://localhost:4200` | Obligatoria | Orígenes exactos separados por coma; `*` no está permitido con credenciales |
| `STANDARD_SESSION_PEPPER` | Base64 fijo no productivo | Base64 fijo de test | Obligatoria | Secreto independiente, mínimo 32 bytes decodificados, para HMAC-SHA-256 |
| `STANDARD_SESSION_INACTIVITY_TIMEOUT` | `30m` | `30m` | `30m` si no se reemplaza | Timeout renovable por actividad |
| `STANDARD_SESSION_ABSOLUTE_TIMEOUT` | `8h` | `8h` | `8h` si no se reemplaza | Límite absoluto no renovable |
| `STANDARD_SESSION_COOKIE_SECURE` | `false` | `false` | Forzado a `true` | Permite HTTP solo en desarrollo/pruebas |
| `SERVER_PORT` | `8082` | `0` (puerto aleatorio) | `8082` | Puerto HTTP |
| `APP_TIME_ZONE` | `America/Lima` | `America/Lima` | `America/Lima` | Zona de Jackson y JDBC/Hibernate |
| `STATIC_LOCATIONS` | Classpath y build Angular local | Solo classpath | Solo classpath | Ubicaciones de recursos, separadas por coma |
| `PREPROCESSING_SERVICE_BASE_URL` | `http://localhost:8090` si no se define | No aplica; se usa `http://preprocessing-service.test` | Obligatoria | URL base del servicio Python consumido internamente por Java |
| `PREPROCESSING_SERVICE_CONNECT_TIMEOUT` | `5s` | `5s` | `5s` | Timeout de conexión Java → Python |
| `PREPROCESSING_PDF_TIMEOUT` | `15s` | `15s` | `15s` | Timeout de lectura exclusivo de PDF |
| `PREPROCESSING_AUDIO_TIMEOUT` | `300s` | `300s` | `300s` | Timeout de lectura exclusivo de transcripción |
| `PREPROCESSING_AUDIO_READY_TIMEOUT_SECONDS` | `300` | No aplica | Operativo DEV | Espera del launcher al readiness del modelo |
| `IDENTIPAT_AI_ENABLED` | `true` | `false` | Obligatoria | Activa la creación del adapter LLM |
| `IDENTIPAT_AI_PROVIDER` | `openai` | `openai` | Obligatoria | Selecciona exactamente `openai` o `gemini` |
| `OPENAI_API_KEY` | Sin default efectivo | Vacía con IA deshabilitada | Obligatoria al habilitar OpenAI | Secreto del SDK oficial |
| `OPENAI_MODEL` | `gpt-5-mini` | Vacío con IA deshabilitada | Obligatoria al habilitar OpenAI | Modelo Responses configurable |
| `OPENAI_TIMEOUT` | `60s` | `60s` | Obligatoria al habilitar OpenAI | Timeout total positivo |
| `GOOGLE_APPLICATION_CREDENTIALS` | Ruta privada sin default | No se usa | ADC del entorno o ruta privada | Archivo ADC local; nunca se versiona ni se carga como texto de dominio |
| `GOOGLE_CLOUD_PROJECT` | `identipat` | Vacío con IA deshabilitada | Obligatoria al habilitar Gemini | Proyecto de Vertex AI |
| `GOOGLE_CLOUD_LOCATION` | `global` | Vacío con IA deshabilitada | Obligatoria al habilitar Gemini | Ubicación de Vertex AI; validar residencia antes de producción |
| `GEMINI_MODEL` | `gemini-3.8-flash` | Vacío con IA deshabilitada | Obligatoria al habilitar Gemini | Modelo externo configurable |
| `GEMINI_API_VERSION` | `v1` | `v1` | Obligatoria y fijada a `v1` | API estable utilizada por `generateContent` |
| `GEMINI_TIMEOUT` | `60s` | `60s` | Obligatoria al habilitar Gemini | Timeout por intento, positivo y menor al lease |
| `ANALYSIS_TEXT_MIN_LENGTH` | `20` | `20` | Configurable | Límite técnico mínimo aplicado al texto normalizado |
| `ANALYSIS_TEXT_MAX_LENGTH` | `20000` | `20000` | Configurable | Límite técnico máximo aplicado al texto normalizado |
| `ANALYSIS_PDF_MAX_FILE_SIZE_BYTES` | `10485760` | `10485760` | Configurable | Máximo funcional PDF (10 MiB) |
| `ANALYSIS_PDF_MAX_PAGES` | `50` | `50` | Configurable | Máximo de páginas aceptadas tras extracción |
| `ANALYSIS_AUDIO_MAX_FILE_SIZE_BYTES` | `20971520` | `20971520` | Configurable | Máximo funcional audio (20 MiB) y techo multipart de archivo |
| `ANALYSIS_AUDIO_MAX_DURATION_SECONDS` | `180` | `180` | Configurable | Duración real máxima tras decodificación |
| `ANALYSIS_MULTIPART_MAX_REQUEST_SIZE` | `21MB` | `21MB` | Configurable | Techo global multipart con margen; PDF conserva su límite propio |
| `ANALYSIS_WORKER_ENABLED` | `true` | `false` | Configurable | Activa el poller; los tests pueden invocar un ciclo manual |
| `ANALYSIS_POLL_INTERVAL` | `2s` | `2s` | Configurable | Intervalo positivo entre polls |
| `ANALYSIS_WORKER_THREADS` | `2` | `2` | Configurable | Threads del executor acotado |
| `ANALYSIS_WORKER_QUEUE_CAPACITY` | `2` | `2` | Configurable | Capacidad local máxima en espera |
| `ANALYSIS_LEASE_DURATION` | `120s` | `120s` | Configurable | Duración positiva del lease PostgreSQL |
| `ANALYSIS_MAX_ATTEMPTS` | `2` | `2` | Configurable | Máximo de invocaciones por análisis |
| `ANALYSIS_RETRY_DELAY` | `5s` | `5s` | Configurable | Backoff durable mediante `next_attempt_at` |
| `ANALYSIS_AI_MAX_OUTPUT_TOKENS` | `6000` | `6000` | Configurable | Límite enviado en `GenerationOptions`; evita truncar la salida estructurada validada |
| `PGADMIN_EMAIL` | Sin default en Compose | No aplica | No aplica | Cuenta local de pgAdmin |
| `PGADMIN_PASSWORD` | Sin default en Compose | No aplica | No aplica | Password local de pgAdmin |

Los valores DEV son conocidos, no productivos y pueden reemplazarse desde el entorno. TEST recibe la conexión a PostgreSQL mediante `@ServiceConnection`; no usa variables de base DEV. PROD no tiene fallback para URL, usuario o password de base de datos, secreto JWT, pepper, versión/hash de consentimiento, orígenes CORS ni configuración de OpenAI/Gemini. Las propiedades del provider inactivo no se enlazan ni bloquean el arranque. El hash no es texto legal: debe calcularse sobre el documento aprobado externamente.

## Servicio de preprocesamiento

Java se comunica internamente con `preprocessing-service` mediante `app.preprocessing.base-url` y
clientes `RestClient` por operación. Conexión usa 5 segundos, PDF 15 segundos y audio 300 segundos;
elevar el timeout de audio no altera PDF. DEV usa
`http://localhost:8090` y permite reemplazarlo con `PREPROCESSING_SERVICE_BASE_URL`; TEST tiene una
URL dummy y sus pruebas usan HTTP simulado; PROD exige esa variable sin fallback. El backend no
consulta health por request. Python replica los límites PDF y audio. Audio se configura con
`PREPROCESSING_AUDIO_MAX_FILE_SIZE_BYTES=20971520`, `PREPROCESSING_AUDIO_MAX_DURATION_SECONDS=180`,
`PREPROCESSING_AUDIO_MODEL=base`, `PREPROCESSING_AUDIO_LANGUAGE=es`,
`PREPROCESSING_AUDIO_DEVICE=cpu`, `PREPROCESSING_AUDIO_COMPUTE_TYPE=int8` y
`PREPROCESSING_AUDIO_MODEL_CACHE_DIR=/models`. Consulta
[preprocessing-service.md](preprocessing-service.md).

## IA generativa: OpenAI o Gemini/Vertex AI

`IDENTIPAT_AI_ENABLED` activa la capa LLM y `IDENTIPAT_AI_PROVIDER` selecciona un único adapter. DEV
usa `true` y `openai` por defecto. El launcher valida la credencial correspondiente; TEST conserva
`false` y no realiza tráfico externo. Un valor vacío o distinto de `openai`/`gemini` falla de forma
saneada cuando la IA está activa.

Cuando `IDENTIPAT_AI_ENABLED=true` y `IDENTIPAT_AI_PROVIDER=openai`, son obligatorios:

| Variable | Uso |
| --- | --- |
| `OPENAI_API_KEY` | Secreto de autenticación; nunca se registra ni se versiona. |
| `OPENAI_MODEL` | Modelo Responses compatible; DEV usa `gpt-5-mini` si no se reemplaza. |
| `OPENAI_TIMEOUT` | Timeout total de la llamada. DEV/TEST usan `60s`; PROD no tiene fallback. |

OpenAI no se contacta durante el arranque ni desde health checks. Los retries internos están
deshabilitados. Consulta [generative-ai-integration.md](generative-ai-integration.md) para el diseño y
el smoke test manual.

Cuando `IDENTIPAT_AI_ENABLED=true` y `IDENTIPAT_AI_PROVIDER=gemini`, son obligatorios proyecto,
ubicación, modelo, API `v1` y timeout. El SDK Google Gen AI 2.5.0 usa Vertex AI con Application
Default Credentials. En desarrollo, `GOOGLE_APPLICATION_CREDENTIALS` apunta a un JSON privado de
cuenta de servicio; el backend no lee ni persiste su contenido. El SDK localiza ADC al construir el
cliente y renueva el token al enviar una solicitud, pero no ejecuta inferencias ni health checks
remotos durante el arranque.

El timeout de Gemini se valida contra `ANALYSIS_LEASE_DURATION`: el lease debe ser estrictamente
mayor. Los retries HTTP del SDK se fijan a un intento total; los retries funcionales permanecen en
el worker y generan una nueva `AiInvocation`.

Conmutación local en PowerShell:

```powershell
$env:IDENTIPAT_AI_PROVIDER="gemini"
$env:GOOGLE_APPLICATION_CREDENTIALS="C:\ruta-privada\service-account.json"
$env:GOOGLE_CLOUD_PROJECT="identipat"
$env:GOOGLE_CLOUD_LOCATION="global"
$env:GEMINI_MODEL="gemini-3.8-flash"
$env:GEMINI_API_VERSION="v1"
$env:GEMINI_TIMEOUT="60s"
# Para volver:
$env:IDENTIPAT_AI_PROVIDER="openai"
```

La existencia de ADC no autoriza pruebas de pago. `GeminiLiveSmokeIT` requiere además
`RUN_GEMINI_LIVE_SMOKE=true`. Antes de PREPROD/PROD deben aprobarse IAM mínimo, API habilitada,
cuotas, costos, privacidad, región y residencia de datos.

## Análisis de texto y worker

Los valores `20`/`20000` son defaults técnicos DEV/TEST y no deben presentarse como una regla
institucional. La creación de análisis exige `IDENTIPAT_AI_ENABLED=true`; si está deshabilitada,
responde `503` y no persiste la consulta. PostgreSQL conserva la cola durable y el executor Java solo
procesa claims ya confirmados. `ANALYSIS_WORKER_ENABLED=false` detiene el scheduler sin eliminar los
métodos internos de un ciclo usados por pruebas.

`ANALYSIS_LEASE_DURATION` debe ser mayor que el timeout efectivo del proveedor, con margen operativo,
porque F1.3 no implementa heartbeat. Duraciones y enteros deben ser positivos; la capacidad de cola
puede ser cero. Consulta [text-analysis-flow.md](text-analysis-flow.md).

## PostgreSQL y esquema

Flyway es la fuente de verdad del esquema en DEV, TEST y PROD. En los tres perfiles `spring.flyway.enabled=true`, `baseline-on-migrate=false` y `spring.jpa.hibernate.ddl-auto=validate`: Flyway aplica las migraciones antes de que Hibernate valide, y Hibernate nunca crea ni evoluciona tablas.

DEV apunta por defecto a PostgreSQL local en `localhost:5433`. TEST usa un PostgreSQL 16 efímero con puerto dinámico mediante Testcontainers y no depende de PostgreSQL local. PROD aplica migraciones versionadas sin baseline automático antes de la validación de Hibernate. Consulta [database-migrations.md](database-migrations.md).

## OpenAPI y Swagger

Los perfiles `dev` y `test` habilitan `springdoc.api-docs` y `springdoc.swagger-ui`; `prod` los deshabilita explícitamente. No hay una variable de entorno que los active en producción por accidente. Las rutas de documentación se publican bajo el contexto de la aplicación: `/v3/api-docs` y `/swagger-ui.html` en desarrollo local. Consulta [api-documentation.md](api-documentation.md).

## Archivos `.env`

`.env` permanece ignorado por Git y `.env.example` contiene una plantilla local completa sin
secretos reales. Docker Compose lo lee desde la raíz; Maven y Spring Boot no lo cargan
automáticamente. El launcher DEV lo carga como variables del proceso. Para otros mecanismos de
arranque, exporta las variables, configúralas en el IDE o proporciónalas mediante la plataforma de
despliegue. No se incorpora ninguna dependencia dotenv.
