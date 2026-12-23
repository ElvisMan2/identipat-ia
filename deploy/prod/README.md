# Preparación de PROD Linux V18

**Estado: configuración versionable; no acredita despliegue ni autorización.** Los comandos de operación de esta página son para una ventana futura aprobada por fase. El servidor referido es Ubuntu 24.04 amd64, 4 vCPU/8 GiB, Caddy nativo en `https://app.identipat.site/`; se debe volver a observar su estado. El servicio de demostración ocupaba 8082 en la última revisión. No tocar Caddy, UFW, SSH ni ese servicio durante esta preparación. Los dos administradores conservan sudo; no necesitan pertenecer al grupo `docker`.

## Contratos y archivos

- `compose.db.yml` es un proyecto independiente (`identipat-prod-db`), con volumen `identipat-prod_pgdata` y red externa `identipat-prod_db`, interna y dedicada. PostgreSQL tiene IP estática aprobada en esa red, alias `identipat-prod-db`, TLS obligatorio y ningún puerto publicado.
- `compose.app.yml` es `identipat-prod-app`: app en redes DB y app, Python solo en `identipat-prod_app` con egress. Solo app publica `127.0.0.1:8082:8082`. `identipat-prod_preprocessing_models` persiste fuera del ciclo Compose. `compose.vertex.yml` añade ADC exclusivamente al backend tras autorización de IA.
- Las redes y volúmenes externos se crean una vez bajo plataforma. La red DB **interna** no bloquea el egress de app y Python a través de la red app. Verificar política de salida hacia Vertex AI y descarga autorizada del modelo de audio antes de activar esos flujos.
- `pg_hba.conf.example` se revisa e instala como `pg_hba.conf`; `hostnossl` se rechaza y `hostssl` usa SCRAM. La ausencia de puertos host y la red interna son controles adicionales. La CA privada de firma permanece fuera de los contenedores.
- `pull_policy: never` impide una descarga implícita. Todas las imágenes se seleccionan por digest aprobado; no hay default permanente. El operador coteja repo digest, ID local, arquitectura `amd64`, release y `PG_MAJOR=16` antes de usar una imagen.

La estructura de custodia existente es `/opt/identipat-ia/{app,config,provisioning,evidence}` (`root:identipat-admin`, directorios 2770), `/etc/identipat-ia/{approvals,certificates,secrets}` (`root:root`, 0700) y `/var/backups/identipat-ia/postgresql` (`root:root`, 0700). No montar `/etc/identipat-ia` entero: solo archivos/dir de cada fase. Docker y quien tenga acceso a su daemon pueden inspeccionar el entorno y los mounts de los contenedores; limitar sudo y Docker a operadores autorizados. No volcar `docker compose config`, `docker inspect`, `env`, logs o material institucional a evidencia pública.

### Inventario de configuración

| Variables o archivo | Consumidor y fase | Valor inicial/default transmitido | Secreto y fuente |
|---|---|---|---|
| `POSTGRES_IMAGE`, `PG_DB_IPV4`, `PG_*_HOST_PATH` | Compose DB | obligatorios; imagen por digest, IP observada de subred aprobada, rutas de custodia | `control-init.secret` y `server.key` sí; plataforma/DBA. DB-only no requiere `open` ni ADC. |
| `PG_MEMORY_LIMIT`, `PG_CPU_LIMIT` | DB | 2g, 1.0 | no; evaluación de plataforma. |
| `IDENTIPAT_IMAGE`, `PREPROCESSING_IMAGE` | Compose APP | obligatorios por digest | no; release aprobado. |
| `RUNTIME_SECRETS_DIR` | Spring APP `configtree` | cuatro archivos: `DB_PASSWORD`, `JWT_SECRET`, `STANDARD_SESSION_PEPPER`, `ANALYSIS_IDEMPOTENCY_HMAC_SECRET` | sí; solo runtime, estable entre reinicios. Nunca CONTROL/OWNER/ADMIN. |
| `PG_CLIENT_CA_HOST_PATH`, `OPEN_AUTH_HOST_PATH`, `IDENTIPAT_OPEN_AUTH_SHA256` | pgjdbc/RuntimeGate APP | CA, JSON y digest externo obligatorios solo al arrancar APP | CA pública y autorización protegida; SHA aprobado por canal separado, no autocalculado como aprobación. |
| `SPRING_PROFILES_ACTIVE`, `SERVER_PORT`, `SERVER_FORWARD_HEADERS_STRATEGY`, `APP_TIME_ZONE` | Spring APP | prod, 8082, framework, America/Lima | no. |
| `DB_URL`, `DB_USER`, `IDENTIPAT_ENV` | Spring/RuntimeGate APP | DNS DB, verify-full, CA, primary; `identipat_prod_runtime`; `F_INSTITUTIONAL` | URL/rol no; contraseña solo configtree. |
| `JWT_EXPIRATION_MS`, `CORS_ALLOWED_ORIGINS`, `STANDARD_SESSION_*` | Spring APP | 3600000 ms, dominio HTTPS, 30m/8h; cookie secure del perfil prod | no; JWT/pepper sí por configtree. |
| `IDENTIPAT_AI_ENABLED`, `ANALYSIS_WORKER_ENABLED`, `IDENTIPAT_AI_PROVIDER` | Spring APP | false/false/gemini; activar juntos con decisión posterior | no. `OPENAI_API_KEY` no se pasa: adapter OpenAI es condicional. |
| `GOOGLE_CLOUD_PROJECT`, `GOOGLE_CLOUD_LOCATION`, `GEMINI_MODEL`, `GEMINI_API_VERSION`, `GEMINI_TIMEOUT` | Gemini, al activar IA | identipat (confirmar proyecto autorizado), global, gemini-3.8-flash, v1, 60s | no. ADC sí, solo override Vertex backend. Lease 120s > timeout 60s. |
| `PREPROCESSING_SERVICE_BASE_URL`, `PREPROCESSING_SERVICE_CONNECT_TIMEOUT`, `PREPROCESSING_PDF_TIMEOUT`, `PREPROCESSING_AUDIO_TIMEOUT`, `PREPROCESSING_IMAGE_TIMEOUT` | Java APP → Python | http://preprocessing:8090, 5s/15s/300s/30s | no. |
| `ANALYSIS_TEXT_*`, `ANALYSIS_PDF_*`, `ANALYSIS_AUDIO_*`, `ANALYSIS_IMAGE_*`, `ANALYSIS_MULTIPART_MAX_REQUEST_SIZE` | Java APP | 20–20000; PDF 10485760 B/50 páginas, 7d/1h; audio 20971520 B/180 s; imagen **habilitada**, 5242880 B/20000000 px, 7d/1h; 21MB | no; defaults de `application.yml`. |
| `ANALYSIS_POLL_INTERVAL`, `ANALYSIS_WORKER_THREADS`, `ANALYSIS_WORKER_QUEUE_CAPACITY`, `ANALYSIS_LEASE_DURATION`, `ANALYSIS_MAX_ATTEMPTS`, `ANALYSIS_RETRY_DELAY`, `ANALYSIS_AI_MAX_OUTPUT_TOKENS` | Java APP | 2s, 1, 1, 120s, 2, 5s, 6000 | no; 1/1 inicio QA conservador. |
| `ANALYSIS_ADMISSION_*`, `ANALYSIS_STANDARD_*`, `ANALYSIS_GLOBAL_MAX_ACTIVE`, `ANALYSIS_AUDIO_MAX_PREPROCESSING` | Java APP | true; 3/h, 10/24h, 3 audio/24h, 1 activo STANDARD, 8 global, 1 audio, TTL 8m, margen 60s, retry 10s | no; política vigente. |
| `ANALYSIS_IDEMPOTENCY_*` | Java APP | required=false, key 64, claim 10m, retention 48h, retry 5s | HMAC sí en configtree, no en `.env`; no cambiar política sin contrato frontend. |
| `PREPROCESSING_ENV/HOST/PORT/LOG_LEVEL` | Python APP | prod, 0.0.0.0, 8090, INFO | no. |
| `PREPROCESSING_PDF_*`, `PREPROCESSING_AUDIO_*`, `PREPROCESSING_IMAGE_*` | Python APP | PDF 10485760 B/50, audio 20971520 B/180 s, imagen 5242880 B/20000000 px y output 5242880 B | no; alineados con Java. |
| `PREPROCESSING_AUDIO_MODEL/LANGUAGE/DEVICE/COMPUTE_TYPE/MODEL_CACHE_DIR`, `HF_HOME`, `HF_HUB_DISABLE_XET` | Python APP | base/es/cpu/int8, /models, /models/.huggingface, 1 | no; caché persistente. |
| `APP_*_LIMIT`, `PREPROCESSING_*_LIMIT`, `JAVA_TOOL_OPTIONS` | Compose APP | 2g/1.5 CPU cada servicio; MaxRAMPercentage=65, ExitOnOutOfMemoryError | no; límites máximos, no reservas; medir antes de escalar. |

El `.env.example` local y QA no cubren todos los límites de imagen; QA tampoco transmite todos los límites Java y carece de RuntimeGate/TLS verify-full. El launcher DEV añade `ANALYSIS_IMAGE_ENABLED=true` y custodia privada. Esas diferencias se registran; no se trasladan mecanismos DEV al servidor. El frontend ya envía `Idempotency-Key`, pero se conserva `required=false` por política vigente. `PREPROCESSING_AUDIO_READY_TIMEOUT_SECONDS` del ejemplo local no aparece en los YAML efectivos ni en el settings Python; no se inyecta aquí.

## 1. Preflight futuro, solo lectura

Registrar release y aprobación antes de operar. Ejecutar en el servidor, con sesión administrativa autorizada; estos ejemplos no cambian recursos:

```bash
uname -m
docker compose version
docker network ls --filter name=identipat-prod
docker volume ls --filter name=identipat-prod
ss -ltn '( sport = :8082 )'
df -h /opt /var /etc
sudo stat -c '%U:%G %a %n' /opt/identipat-ia/{app,config,provisioning,evidence} /etc/identipat-ia/{approvals,certificates,secrets} /var/backups/identipat-ia/postgresql
```

Identificar contenedores/redes/volúmenes existentes por nombre, propietario y subred; elegir CIDR DB sin solape y dirección estática dentro de él. No inventar IP ni asumir que 8082 esté libre. Definir retiro coordinado del hello world y rollback con su dueño. Confirmar capacidad, salida de red, backup, rutas y permisos. Revisar la configuración efectiva y el modo de recarga de Caddy: si todavía dirige el dominio público a 8082, arrancar la app en loopback la expondría inmediatamente. Las comprobaciones de imagen, variables y digests se hacen **en la fase que los consume**, abajo. `docker compose ... config --quiet` valida sintaxis/interpolación, pero no demuestra ausencia de colisión CIDR, PG16, TLS, ACL ni procedencia de un digest.

## 2. Custodia y DB futura

Plataforma instalará bajo sudo las rutas ya acordadas. Copiar los Compose revisados a `/opt/identipat-ia/app`, el HBA revisado a `/opt/identipat-ia/config/pg_hba.conf` y guardar variables no sensibles en archivos separados `db.env` y `app.env` bajo `/opt/identipat-ia/config`. No poner contraseñas en ellos. La clave servidor y su certificado tendrán SAN DNS `identipat-prod-db`, cadena confiable por `root.crt` cliente; la clave de firma CA jamás se monta. Revisar caducidad, uso de clave y cadena. El material servidor puede ser `root:root` 0600/0644 en custodia: el entrypoint root de DB lo copia a tmpfs 0700 con nombre de usuario `postgres`, clave 0600. Confirmar UID/GID efectivos de la imagen por `docker image inspect` y un preflight autorizado antes de arrancar; no asumir número del UID.

El `control-init.secret` se usa solo al inicializar el volumen nuevo y se custodia estable para recuperación. El entrypoint lo copia a tmpfs privado de PostgreSQL. Los roles `identipat_prod_owner` y `identipat_prod_runtime` se crean por DBA como LOGIN NOINHERIT, sin privilegios elevados ni membresía; CONTROL (`identipat_prod_control`) es superusuario directo y distinto. No crear aún `identipat_prod`: `create` exige ausencia. El volumen nuevo y la DB se respaldan separadamente. Revisar HBA y acceso local/hostssl con el DBA.

**Chequeo DB, antes de su `config`/`up`.** Cargar el `db.env` no sensible ya revisado; comprobar solo las variables usadas por `compose.db.yml`, el digest PG16 y las rutas montadas. El ID local, arquitectura y origen deben corresponder al release aprobado. Aquí no existe aún `IDENTIPAT_OPEN_AUTH_SHA256`, ni se requiere `app.env` o ADC:

```bash
set -a; . /opt/identipat-ia/config/db.env; set +a
[[ "${POSTGRES_IMAGE:-}" =~ ^[^[:space:]]+@sha256:[0-9a-f]{64}$ ]] || exit 1
[[ -n "${PG_DB_IPV4:-}" ]] || exit 1
for path in "$PG_CONTROL_PASSWORD_HOST_PATH" "$PG_SERVER_KEY_HOST_PATH" \
  "$PG_SERVER_CERT_HOST_PATH" "$PG_CLIENT_CA_HOST_PATH" "$PG_HBA_HOST_PATH"; do
  [[ -f "$path" && -r "$path" ]] || exit 1
done
docker image inspect "$POSTGRES_IMAGE" --format '{{.Id}} {{.Architecture}}'
docker image inspect "$POSTGRES_IMAGE" --format '{{range .Config.Env}}{{println .}}{{end}}' | grep '^PG_MAJOR=16$'
cd /opt/identipat-ia/app
docker compose --env-file /opt/identipat-ia/config/db.env -f compose.db.yml config --quiet
```

Una vez autorizado crear infraestructura nueva, ejemplos de comandos (usar CIDR y IP aprobados; verificar nombres inexistentes inmediatamente antes):

```bash
docker network create --driver bridge --internal --subnet '<CIDR_DB_APROBADO>' identipat-prod_db
docker network create --driver bridge identipat-prod_app
docker volume create identipat-prod_pgdata
docker volume create identipat-prod_preprocessing_models
cd /opt/identipat-ia/app
docker compose --env-file /opt/identipat-ia/config/db.env -f compose.db.yml up -d --no-build
docker compose --env-file /opt/identipat-ia/config/db.env -f compose.db.yml ps
```

Comprobar, bajo autorización de conexión DBA, `server_version_num` 16.x, primario, `inet_server_addr()::text` exacto (puede incluir `/32`), puerto 5432, TLS, roles y base ausente. El `pg_isready` de healthcheck solo informa disponibilidad. Confirmar que runtime no tiene CONNECT sobre el destino antes de `open`. Si el volumen/DB/rol queda parcial, conservar evidencia y detener la fase; no repetir `create` ni borrar volúmenes para forzar un estado limpio.

Para inicializar los roles en una sesión de mantenimiento autorizada, el DBA entra por socket local con `PGPASSWORD` entregado por su gestor, sin teclearlo en argv. Dentro de `psql`, crea roles distintos y establece claves con `\password`, que pregunta sin incluirlas en el historial SQL. Comprobar en catálogo que no hay membresías, privilegios elevados ni base objetivo antes de proponer `create`:

```bash
docker compose --env-file /opt/identipat-ia/config/db.env -f compose.db.yml exec -e PGPASSWORD db psql -X -v ON_ERROR_STOP=1 -U identipat_prod_control -d postgres
```

```sql
CREATE ROLE identipat_prod_owner LOGIN NOINHERIT;
CREATE ROLE identipat_prod_runtime LOGIN NOINHERIT;
\password identipat_prod_owner
\password identipat_prod_runtime
SELECT rolname, rolcanlogin, rolsuper, rolcreatedb, rolcreaterole, rolreplication, rolbypassrls, rolinherit
FROM pg_roles WHERE rolname IN ('identipat_prod_owner', 'identipat_prod_runtime');
SELECT datname FROM pg_database WHERE datname = 'identipat_prod';
```

Si roles ya existen, no ejecutar `CREATE ROLE`: investigar la propiedad y el estado; no adoptar automáticamente. Desde una sesión TCP/TLS autorizada en el contenedor DB, con CA pública montada y contraseña CONTROL del gestor, verificar identidad observada antes de redactar target:

```bash
docker compose --env-file /opt/identipat-ia/config/db.env -f compose.db.yml exec \
  -e PGPASSWORD -e PGSSLMODE=verify-full -e PGSSLROOTCERT=/run/setup/root.crt db \
  psql -XAt -v ON_ERROR_STOP=1 -h identipat-prod-db -p 5432 -U identipat_prod_control -d postgres \
  -c "SELECT current_setting('server_version_num'), pg_is_in_recovery(), inet_server_addr()::text, inet_server_port(), ssl FROM pg_stat_ssl WHERE pid=pg_backend_pid()"
```

## 3. CLI D.4: create, bootstrap, permisos y open

El CLI está en `/app/app.jar` de **la misma imagen por digest** que después ejecutará la app. `scripts/smoke-integrated-image.sh` lo inicia con `-Dloader.main=com.mnk.identipatia.provisioning.ProvisioningCli -cp /app/app.jar org.springframework.boot.loader.launch.PropertiesLauncher`. `ProvisioningTarget.jdbcUrl()` exige `sslmode=verify-full` y primario; la CA se instala en `/run/cli/.postgresql/root.crt` mediante `-Duser.home=/run/cli`. Probar lectura y verificación de CA en preflight con conexión autorizado. No pasar contraseñas por argumentos ni imprimir entorno. Docker expone variables de contenedor a administradores del daemon.

Preparar el área `/opt/identipat-ia/provisioning/cli-input` con target/manifiesto/open aprobados, y `/opt/identipat-ia/provisioning/receipt` para salida nueva. Para UID 10001:10001 de la imagen, usar subdirectorios `root:10001` 0550 para entrada/CA, archivos 0440, y salida `root:10001` 0770; conservar padres operativos `root:identipat-admin` 2770. El archivo de recibo **no debe existir** antes de `create` (`CREATE_NEW`). En app, `RUNTIME_SECRETS_DIR` contiene exactamente cuatro archivos de una sola línea nombrados `DB_PASSWORD`, `JWT_SECRET`, `STANDARD_SESSION_PEPPER`, `ANALYSIS_IDEMPOTENCY_HMAC_SECRET`: directorio `root:10001` 0550 y archivos `root:10001` 0440, bajo padre `/etc/identipat-ia/secrets` 0700. Son claves persistentes, generadas por el operador con fuente criptográfica; pepper es Base64 de al menos 32 bytes decodificados, JWT/HMAC satisfacen validadores reales. CA pública y autorización JSON se montan por archivo, legibles para 10001, sin abrir la custodia padre. Verificar permisos dentro del contenedor antes del arranque. El password ADMIN se custodia solo para bootstrap/open; jamás entra al backend.

Crear un target JSON con `environment=F_INSTITUTIONAL`, host `identipat-prod-db`, puerto 5432, `database=identipat_prod`, `maintenanceDatabase=postgres`, roles `identipat_prod_control`/`identipat_prod_owner`/`identipat_prod_runtime`, `operationId` UUID no cero, `approvalReference` externa y `expectedServerAddress` igual al valor observado. Obtener aprobación **externa de los bytes y digest SHA-256** del target; el operador verifica coincidencia antes de ejecutar, pero su propio hash no constituye aprobación. El recibo debe registrar el OID, dirección, puerto y operación reales. Se necesitan 18 migraciones exitosas y las postcondiciones de D.4.

El siguiente patrón usa secretos ya inyectados por el gestor de plataforma al entorno de la shell protegida, sin valores literales en comandos. Se ejecuta una acción por autorización, con la red DB y el artefacto exacto; no montar `/etc/identipat-ia` entero. Los nombres de variables se pasan a Docker por nombre (`-e NOMBRE`), no por valor en argv. Limpiar el entorno de la shell al terminar. No usar el runner sintético `v18-ci-v1`:

**Chequeo D.4.** Verificar el digest de la imagen integrada antes de `create`, sin pedir todavía las imágenes Python ni la autorización `open` de APP. Antes de **cada acción**, comparar los bytes custodiados con el digest de aprobación externa disponible para esa fase. El manifiesto se comprueba desde `bootstrap`; la autorización de apertura, solo antes de `open`. La comparación local no emite aprobación:

```bash
cd /opt/identipat-ia/app
APP_IMAGE='<APP_REPO@sha256:...>'  # sustituir solo por digest de release aprobado
[[ "$APP_IMAGE" =~ ^[^[:space:]]+@sha256:[0-9a-f]{64}$ ]] || exit 1
docker image inspect "$APP_IMAGE" --format '{{.Id}} {{.Architecture}}'
approved_bytes_match() {
  local approved="$1" path="$2"
  [[ "$approved" =~ ^[0-9a-f]{64}$ && -r "$path" ]] &&
    [[ "$(sha256sum "$path" | cut -d ' ' -f 1)" == "$approved" ]]
}
cli() {
  local action="$1"
  shift
  local -a cli_env=(-e IDENTIPAT_APPROVED_TARGET_SHA256 -e IDENTIPAT_MIGRATOR_PASSWORD)
  case "$action" in
    create) cli_env+=(-e IDENTIPAT_CONTROL_PASSWORD) ;;
    bootstrap) cli_env+=(-e IDENTIPAT_APPROVED_MANIFEST_SHA256 -e IDENTIPAT_ADMIN_PASSWORD) ;;
    prepare-permissions) ;;
    open) cli_env+=(-e IDENTIPAT_APPROVED_MANIFEST_SHA256 -e IDENTIPAT_ADMIN_PASSWORD -e IDENTIPAT_APPROVED_OPEN_SHA256) ;;
    *) return 2 ;;
  esac
  docker run --rm --pull never --network identipat-prod_db \
    --entrypoint java \
    --mount type=bind,source=/opt/identipat-ia/provisioning/cli-input,target=/run/input,readonly \
    --mount type=bind,source=/opt/identipat-ia/provisioning/receipt,target=/run/receipt \
    --mount type=bind,source=/opt/identipat-ia/config/cli-trust,target=/run/cli,readonly \
    "${cli_env[@]}" \
    "$APP_IMAGE" -Duser.home=/run/cli \
    -Dloader.main=com.mnk.identipatia.provisioning.ProvisioningCli \
    -cp /app/app.jar org.springframework.boot.loader.launch.PropertiesLauncher "$action" "$@"
}
# Fase create aprobada; solo target, CONTROL y OWNER en entorno protegido:
approved_bytes_match "$IDENTIPAT_APPROVED_TARGET_SHA256" /opt/identipat-ia/provisioning/cli-input/target.json || exit 1
[[ -n "${IDENTIPAT_CONTROL_PASSWORD:-}" && -n "${IDENTIPAT_MIGRATOR_PASSWORD:-}" ]] || exit 1
cli create /run/input/target.json /run/receipt/receipt.json
# Fase bootstrap aprobada; target, OWNER, manifiesto y ADMIN:
approved_bytes_match "$IDENTIPAT_APPROVED_TARGET_SHA256" /opt/identipat-ia/provisioning/cli-input/target.json || exit 1
approved_bytes_match "$IDENTIPAT_APPROVED_MANIFEST_SHA256" /opt/identipat-ia/provisioning/cli-input/manifest.json || exit 1
[[ -n "${IDENTIPAT_MIGRATOR_PASSWORD:-}" && -n "${IDENTIPAT_ADMIN_PASSWORD:-}" ]] || exit 1
cli bootstrap /run/input/target.json /run/receipt/receipt.json /run/input/manifest.json
# Misma fase, luego de postcondiciones de bootstrap y con CONNECT aún cerrado:
approved_bytes_match "$IDENTIPAT_APPROVED_TARGET_SHA256" /opt/identipat-ia/provisioning/cli-input/target.json || exit 1
[[ -n "${IDENTIPAT_MIGRATOR_PASSWORD:-}" ]] || exit 1
cli prepare-permissions /run/input/target.json /run/receipt/receipt.json
# Fase open aprobada de manera independiente:
approved_bytes_match "$IDENTIPAT_APPROVED_TARGET_SHA256" /opt/identipat-ia/provisioning/cli-input/target.json || exit 1
approved_bytes_match "$IDENTIPAT_APPROVED_MANIFEST_SHA256" /opt/identipat-ia/provisioning/cli-input/manifest.json || exit 1
approved_bytes_match "$IDENTIPAT_APPROVED_OPEN_SHA256" /opt/identipat-ia/provisioning/cli-input/open-authorization.json || exit 1
[[ -n "${IDENTIPAT_MIGRATOR_PASSWORD:-}" && -n "${IDENTIPAT_ADMIN_PASSWORD:-}" ]] || exit 1
cli open /run/input/target.json /run/receipt/receipt.json /run/input/open-authorization.json /run/input/manifest.json
```

El patrón inyecta solo las variables necesarias por acción: `create` target/control/owner, `bootstrap` target/owner/manifest/admin, `prepare-permissions` target/owner, `open` target/owner/manifest/admin/open. Nunca transportar CONTROL a bootstrap/open ni ADMIN a app. Antes de cada comando, plataforma comprueba que todos los digests aprobados coinciden con los bytes custodiados y que los secretos requeridos están presentes. Registrar recibos redactados en `/opt/identipat-ia/evidence` sin contenido ni credenciales.

El manifiesto real tiene `fixture=false`, mismo operationId/ambiente/aprobación del target, `sourceReference` y `sourceVersion` aprobadas; siete guías ACTIVE, una por tipo de protección, aviso de reporte, documento legal con historial, y atributos del ADMIN inicial. Los hashes canónicos se calculan con los contratos `BootstrapManifest`/hashers tras aprobación del **contenido real** por áreas responsables. No usar `e-fixture-build.ps1`, textos de ejemplo ni datos de E/DEV/CI. Una aprobación independiente cubre manifiesto y bootstrap. `prepare-permissions` debe dejar SELECT/CRUD mínimos, sin CONNECT/TEMP/CREATE ni ownership/membresías para runtime. Revisar ACL con DBA. Para `open`, otra aprobación independiente incluye `operationId`, ambiente, DB, OID, dirección, puerto, runtimeRole, SHA del manifiesto y referencia distinta de create; el CLI comprueba contenido y concede CONNECT. No hacer GRANT manual.

## 4. APP, validación y activación futura

Después de `open` y de autorizar arranque, colocar el JSON de apertura y su digest externo en custodia; `IDENTIPAT_OPEN_AUTH_SHA256` va en `app.env`, sin recalcularlo como autorización. La app monta CA, JSON y los cuatro secretos runtime, **no** las contraseñas CONTROL/OWNER/ADMIN ni clave de firma. UID 10001 debe poder leerlos; confirmar con un probe de lectura autorizado. `RuntimeGate` verifica JSON/digest, ambiente, OID, dirección, puerto, rol directo, PG16, V18, contenido y derechos antes de HTTP/worker. La salud de DB no sustituye esa guarda.

**Chequeo APP, posterior a `open` y anterior a sustituir la demo.** Cargar solo el `app.env` no sensible ya revisado. Cotejar que `IDENTIPAT_IMAGE` es el mismo digest usado en D.4, que ambas imágenes están disponibles localmente, que el digest de apertura proviene de la aprobación separada y coincide con el JSON montado, que los archivos de runtime/CA existen y que IA/worker siguen apagados. `compose.app.yml` consume estas variables; no necesita `POSTGRES_IMAGE`, la contraseña CONTROL ni ADC:

```bash
set -a; . /opt/identipat-ia/config/app.env; set +a
D4_APP_IMAGE='<DIGEST_APP_UTILIZADO_EN_D.4>'  # leer del recibo de release aprobado, no de un tag móvil
for image in "$IDENTIPAT_IMAGE" "$PREPROCESSING_IMAGE"; do
  [[ "$image" =~ ^[^[:space:]]+@sha256:[0-9a-f]{64}$ ]] || exit 1
  docker image inspect "$image" --format '{{.Id}} {{.Architecture}}'
done
[[ "$IDENTIPAT_IMAGE" == "$D4_APP_IMAGE" ]] || exit 1
[[ "${IDENTIPAT_OPEN_AUTH_SHA256:-}" =~ ^[0-9a-f]{64}$ ]] || exit 1
[[ "$(sha256sum "$OPEN_AUTH_HOST_PATH" | cut -d ' ' -f 1)" == "$IDENTIPAT_OPEN_AUTH_SHA256" ]] || exit 1
[[ -d "$RUNTIME_SECRETS_DIR" && -r "$PG_CLIENT_CA_HOST_PATH" && -r "$OPEN_AUTH_HOST_PATH" ]] || exit 1
[[ "${IDENTIPAT_AI_ENABLED:-false}" == false && "${ANALYSIS_WORKER_ENABLED:-false}" == false ]] || exit 1
cd /opt/identipat-ia/app
docker compose --env-file /opt/identipat-ia/config/app.env -f compose.app.yml config --quiet
```

**Poner Caddy en mantenimiento o acceso restringido antes de sustituir 8082.** El binding `127.0.0.1:8082` del Compose impide acceso directo externo, pero Caddy puede reenviarlo desde `https://app.identipat.site/` de inmediato. El responsable de Caddy debe guardar la configuración definitiva vigente, preparar y validar una configuración temporal que sirva mantenimiento (`503`) o limite el acceso a operadores aprobados (`403` para los demás), y aplicarla en una ventana autorizada **antes** de detener la demo. Confirmar desde un cliente externo no autorizado que el dominio ya no envía solicitudes al upstream 8082; si falla, no sustituir la demo ni arrancar APP. Usar las rutas y el mecanismo de recarga reales que se hayan observado en preflight, sin cambiar UFW/SSH. Si Caddy se administra por archivo y systemd, el patrón futuro es:

```bash
sudo caddy validate --config '<RUTA_CONFIG_CADDY_TEMPORAL_APROBADA>'
sudo systemctl reload caddy
# Desde un cliente externo no autorizado: esperar 503 (mantenimiento) o 403 (restricción).
curl --silent --show-error --output /dev/null --write-out '%{http_code}\n' https://app.identipat.site/legal-document
```

La recarga solo procede después de instalar la configuración temporal validada en la ruta activa, según el procedimiento del responsable del proxy. Mantener esa barrera durante el retiro coordinado de la demo, el arranque y todas las pruebas privadas; confirmar que 8082 queda libre antes de `up`. Con Caddy en mantenimiento, la prueba de `http://127.0.0.1:8082` se hace localmente en el servidor y **no** comprueba acceso HTTPS público. Si se eligió acceso restringido, probar HTTPS únicamente desde un cliente autorizado y confirmar por separado el rechazo de clientes no autorizados.

Probe futuro mínimo usando la imagen exacta y rutas ya aprobadas, sin imprimir contenido. Cargar primero `app.env` no sensible en la shell del operador. Fallar si UID/GID o lectura difieren:

```bash
docker run --rm --pull never --network none --entrypoint sh \
  --mount "type=bind,source=$RUNTIME_SECRETS_DIR,target=/run/runtime,readonly" \
  --mount "type=bind,source=$PG_CLIENT_CA_HOST_PATH,target=/run/trust/root.crt,readonly" \
  --mount "type=bind,source=$OPEN_AUTH_HOST_PATH,target=/run/approvals/open-authorization.json,readonly" \
  "$IDENTIPAT_IMAGE" -ec '
    test "$(id -u):$(id -g)" = 10001:10001
    for f in /run/runtime/DB_PASSWORD /run/runtime/JWT_SECRET \
      /run/runtime/STANDARD_SESSION_PEPPER /run/runtime/ANALYSIS_IDEMPOTENCY_HMAC_SECRET \
      /run/trust/root.crt /run/approvals/open-authorization.json; do
      test -s "$f" && test -r "$f" && : < "$f" || exit 1
    done'
```

```bash
cd /opt/identipat-ia/app
docker compose --env-file /opt/identipat-ia/config/app.env -f compose.app.yml up -d --no-build
docker compose --env-file /opt/identipat-ia/config/app.env -f compose.app.yml ps
curl --fail --silent --show-error http://127.0.0.1:8082/legal-document >/dev/null
```

Comprobar por canal autorizado sesión real TLS `pg_stat_ssl`, rol/runtime, OID, esquema V18, `/legal-document`, SPA, assets, CORS/cookies, ADMIN y funciones sin IA. Estas son pruebas privadas bajo la barrera de Caddy; no constituyen autorización de apertura al público.

**Chequeo Vertex, solo si se autoriza IA posteriormente.** Confirmar proyecto Vertex aprobado, ADC legible solo en backend, salida HTTPS y lease 120s > timeout Gemini 60s. Actualizar `app.env` con `IDENTIPAT_AI_ENABLED=true`, `ANALYSIS_WORKER_ENABLED=true` y `VERTEX_ADC_HOST_PATH` autorizado; volver a cargarlo, comprobar los insumos de esta fase y resolver **ambos** archivos Compose antes de iniciar. El override no altera DB ni monta ADC en Python:

```bash
set -a; . /opt/identipat-ia/config/app.env; set +a
[[ "${IDENTIPAT_AI_ENABLED:-}" == true && "${ANALYSIS_WORKER_ENABLED:-}" == true ]] || exit 1
[[ -n "${GOOGLE_CLOUD_PROJECT:-}" && -n "${VERTEX_ADC_HOST_PATH:-}" && -r "$VERTEX_ADC_HOST_PATH" ]] || exit 1
[[ "${ANALYSIS_LEASE_DURATION:-120s}" == 120s && "${GEMINI_TIMEOUT:-60s}" == 60s ]] || exit 1
cd /opt/identipat-ia/app
docker compose --env-file /opt/identipat-ia/config/app.env -f compose.app.yml -f compose.vertex.yml config --quiet
# Solo con la autorización operativa posterior:
docker compose --env-file /opt/identipat-ia/config/app.env -f compose.app.yml -f compose.vertex.yml up -d --no-build
```

Hacer smoke privado de texto/PDF/audio/imagen con datos aprobados, auditar sin guardar input/prompt/raw/resultado completo ni metadata de proveedor para STANDARD. Python no recibe ADC. Si se decide abrir inicialmente sin IA, conservar ambos flags en false y omitir esta fase hasta otra autorización.

**Apertura pública separada.** Tras aceptar pruebas privadas, contenido legal, seguridad, respaldo y alcance funcional, solicitar autorización explícita para retirar mantenimiento/restricción. El responsable del proxy valida y restaura la configuración Caddy definitiva aprobada que dirige `app.identipat.site` al backend en loopback, y comprueba la respuesta desde un cliente público. Este paso es distinto de `open` (CONNECT de DB), del arranque APP y de activar Vertex. Si falla la verificación, volver a la configuración temporal restringida y conservar el destino para diagnóstico; no dejar el proxy público apuntando a una app no aceptada.

```bash
sudo caddy validate --config '<RUTA_CONFIG_CADDY_DEFINITIVA_APROBADA>'
sudo systemctl reload caddy
# Solo después de restaurar la configuración definitiva y autorizar tráfico público:
curl --fail --silent --show-error https://app.identipat.site/legal-document >/dev/null
```

## 5. Operación, respaldo y contingencia

Backup de PostgreSQL debe incluir datos, roles y configuración (con custodia de secretos/CA/aprobaciones por mecanismo separado), cifrado, prueba de restauración posterior en destino **aislado**, RPO/RTO aprobados y registro de OID distinto en restauración. No reutilizar autorización open ni apuntar runtime al destino restaurado sin un nuevo proceso de identidad y aprobación. Retener evidencia redactada y rotar logs sin contenido sensible.

Para parada planificada, detener primero el proyecto app y después DB solo si corresponde a mantenimiento aprobado; usar `docker compose ... stop`, sin `down -v`, prune, borrado de volúmenes ni recreación automática. En incidente de RuntimeGate, TLS, identidad, permisos o datos, retirar tráfico y detener app, conservar DB/volúmenes/recibos para análisis. Rollback de imagen solo a un release **compatible con V18** y digest aprobado; no hacer downgrade de esquema. Actualizaciones por digest exigen preflight, respaldo, ventana y aprobación nuevos. Los comandos de esta página no fueron ejecutados en la tarea de configuración.
