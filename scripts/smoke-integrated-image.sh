#!/usr/bin/env bash
set -euo pipefail
shopt -s inherit_errexit

# The CI delegation is a repository administrator's explicit policy record. It is not
# a credential and cannot authorize any endpoint, image or document supplied by a PR.
require_smoke_authority() {
  local mode=$1 authority=$2
  [[ $authority =~ ^v18-ci-v1/[A-Za-z0-9][A-Za-z0-9._-]{7,69}$ ]] || {
    echo 'Missing approved V18 smoke policy reference (v18-ci-v1/<record>).' >&2
    return 1
  }
  case "$mode" in
    hosted)
      [[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted &&
         ${RUNNER_OS:-} == Linux && ${GITHUB_RUN_ID:-} =~ ^[0-9]+$ &&
         ${GITHUB_RUN_ATTEMPT:-} =~ ^[0-9]+$ &&
         ${GITHUB_EVENT_NAME:-} =~ ^(pull_request|push|workflow_dispatch)$ ]]
      ;;
    local) [[ -t 0 ]] ;;
    *) return 1 ;;
  esac
}

digest() { sha256sum < "$1" | cut -d' ' -f1; }
require_digest() {
  [[ $2 =~ ^[0-9a-f]{64}$ && $(digest "$1") == "$2" ]]
}

pg_observed_address() {
  local observation=$1 address octet
  [[ $observation =~ ^([0-9]{1,3}(\.[0-9]{1,3}){3}/32)\|5432$ ]] || return 1
  address=${BASH_REMATCH[1]}
  local IFS=.
  for octet in ${address%/32}; do
    (( 10#$octet <= 255 )) || return 1
  done
  printf '%s\n' "$address"
}

require_empty_name() {
  local existing
  existing=$(d "$1" ls "${@:2}") && [[ -z $existing ]]
}

transfer_tls_material() (
  local helper=$1 custody=$2 cert_public key_public
  local cert="$custody/public/ca.crt" key="$custody/pg-tls/server.key"
  umask 077
  set -o noclobber
  # Read from the running mount namespace and send PEM only to files in private custody.
  if ! d exec "$helper" cat /keys/server.crt > "$cert" 2>/dev/null ||
     ! d exec "$helper" cat /keys/server.key > "$key" 2>/dev/null ||
     [[ ! -s $cert || ! -s $key ]]; then
    echo 'TLS material transfer failed or returned an empty file.' >&2
    return 1
  fi
  if ! cert_public=$(openssl x509 -in "$cert" -noout -pubkey 2>/dev/null) ||
     ! key_public=$(openssl pkey -in "$key" -passin pass: -pubout 2>/dev/null) ||
     [[ -z $cert_public || $cert_public != "$key_public" ]]; then
    echo 'Transferred TLS certificate and private key do not match.' >&2
    return 1
  fi
  cp -- "$cert" "$custody/public/.postgresql/root.crt" &&
    cp -- "$cert" "$custody/pg-tls/server.crt" &&
    chmod 0444 "$cert" "$custody/public/.postgresql/root.crt" "$custody/pg-tls/server.crt" &&
    chmod 0400 "$key"
)

prepare_app_trust() {
  local custody=$1
  mkdir -- "$custody/app-trust" &&
    cp -- "$custody/public/"{open.json,ca.crt} "$custody/app-trust/" &&
    chmod 0444 "$custody/app-trust/"{open.json,ca.crt} &&
    chmod 0755 "$custody/app-trust"
}

check_runtime_inputs() {
  local image=$1
  shift
  # The image's default USER and the launcher's exact mounts apply to this probe.
  d run --rm --pull never --name "$network-runtime-check" --label "$label" \
    --network none "$@" --entrypoint sh "$image" -ec '
      if [ "$(id -u)" != 10001 ] || [ "$(id -g)" != 10001 ]; then
        echo "Runtime image must use UID/GID 10001:10001." >&2
        exit 1
      fi
      for path do
        if ! { [ -f "$path" ] && [ -s "$path" ] && [ -r "$path" ] && : < "$path"; } 2>/dev/null; then
          printf "Missing, empty or unreadable runtime input: %s\n" "$path" >&2
          exit 1
        fi
      done
    ' runtime-check /run/ci/open.json /run/ci/ca.crt /run/runtime/DB_PASSWORD \
      /run/runtime/JWT_SECRET /run/runtime/ANALYSIS_IDEMPOTENCY_HMAC_SECRET /run/runtime/STANDARD_SESSION_PEPPER
}

redact_runtime_diagnostics() {
  # Only fixed labels and explicitly allowed exception classes can leave this filter.
  awk '
    function emit(line) { if (!seen[line]++) print line }
    {
      frame = $0
      sub(/^[[:space:]]*(Caused by: |Suppressed: )?/, "", frame)
      if (match(frame, /^[[:alnum:]_.$]+[[:space:]]*:/)) {
        type = substr(frame, RSTART, RLENGTH)
        sub(/[[:space:]]*:$/, "", type)
        if (type ~ /^(java[.]lang[.](IllegalStateException|IllegalArgumentException)|java[.]io[.](FileNotFoundException|IOException)|java[.]nio[.]file[.](AccessDeniedException|NoSuchFileException)|java[.]net[.](ConnectException|UnknownHostException|SocketTimeoutException)|java[.]security[.]cert[.]CertPathValidatorException|javax[.]net[.]ssl[.](SSLException|SSLHandshakeException|SSLPeerUnverifiedException)|org[.]postgresql[.]util[.]PSQLException|org[.]springframework[.]boot[.]context[.]config[.]ConfigDataResourceNotFoundException|org[.]springframework[.]boot[.]context[.]properties[.](ConfigurationPropertiesBindException|bind[.]BindException)|org[.]springframework[.]beans[.]factory[.](BeanCreationException|UnsatisfiedDependencyException)|org[.]hibernate[.](tool[.]schema[.]spi[.]SchemaManagementException|exception[.]JDBCConnectionException)|com[.]zaxxer[.]hikari[.]pool[.]HikariPool[$]PoolInitializationException)$/) {
          emit("Runtime exception: " type)
        }
      }
      if (index($0, "Operational startup denied")) emit("RuntimeGate refused startup.")
      if (index($0, "Opening authorization digest mismatch")) emit("Opening authorization digest mismatch.")
      if (index($0, "Runtime destination mismatch")) emit("Runtime destination mismatch.")
      if (index($0, "Missing runtime gate input")) emit("Required RuntimeGate configuration is missing.")
      if ($0 ~ /Permission denied|AccessDeniedException/) emit("A runtime resource could not be read.")
      if ($0 ~ /PKIX|certificate_unknown|SSLHandshakeException|hostname.*(verified|verification)/) emit("TLS peer verification failed.")
      if (index($0, "password authentication failed")) emit("PostgreSQL rejected runtime authentication.")
      if (index($0, "Could not resolve placeholder")) emit("A required Spring configuration property is missing.")
      if (index($0, "Schema-validation:")) emit("Hibernate schema validation failed.")
    }
    END { if (!length(seen)) print "No recognized exception in the last 200 runtime log lines." }
  '
}

wait_for_app_http() {
  local attempts=$1 status attempt
  for ((attempt = 1; attempt <= attempts; attempt++)); do
    if status=$(http --output /dev/null --write-out '%{http_code}' "$base/legal-document" 2>/dev/null) &&
        [[ $status =~ ^[2-5][0-9]{2}$ ]]; then
      return 0
    fi
    if [[ $(d container inspect --format '{{.State.Running}}' "$app" 2>/dev/null) != true ]]; then
      stage=spring-boot-start
      echo 'Spring Boot container stopped or could not be inspected before HTTP responded.' >&2
      return 1
    fi
    if (( attempt < attempts )); then sleep 1; fi
  done
  echo 'HTTP readiness timed out while the Spring Boot container was running.' >&2
  return 1
}

expect_http_status() {
  local route=$1 expected=$2 status
  shift 2
  if ! status=$(http --write-out '%{http_code}' "$@" "$base$route" 2>/dev/null) ||
      [[ ! $status =~ ^[2-5][0-9]{2}$ ]]; then
    echo 'HTTP probe did not return a valid status.' >&2
    return 1
  fi
  if [[ $status != "$expected" ]]; then
    printf 'Unexpected HTTP status: expected %s, got %s.\n' "$expected" "$status" >&2
    return 1
  fi
}

check_legal_json() {
  jq -e --slurp --slurpfile manifest "$2" '
    length == 1 and (.[0] | type == "object" and
      .documentId == $manifest[0].legal.id and .title == $manifest[0].legal.title and
      .contentHtml == $manifest[0].legal.html and .contentHash == $manifest[0].legal.sha256 and
      (.updatedAt | type == "string" and length > 0))
  ' "$1" >/dev/null 2>&1
}

check_api_404_json() {
  jq -es 'length == 1 and (.[0] | type == "object" and .status == 404)' "$1" >/dev/null 2>&1
}

check_runtime_pool_tls() {
  local summary total encrypted cleartext missing
  # Only the isolated harness control role can observe SSL for another role.
  if ! summary=$(pg ci_control "$control_password" "$db" "
      select count(*), count(*) filter (where s.ssl is true),
             count(*) filter (where s.ssl is false), count(*) filter (where s.ssl is null)
      from pg_catalog.pg_stat_activity a
      left join pg_catalog.pg_stat_ssl s using (pid)
      where a.usename = 'ci_runtime' and a.datname = current_database()" 2>/dev/null); then
    echo 'Could not query JDBC pool TLS using the synthetic CI observer.' >&2
    return 1
  fi
  if [[ ! $summary =~ ^(0|[1-9][0-9]*)\|(0|[1-9][0-9]*)\|(0|[1-9][0-9]*)\|(0|[1-9][0-9]*)$ ]]; then
    echo 'Invalid JDBC pool TLS observation.' >&2
    return 1
  fi
  total=${BASH_REMATCH[1]} encrypted=${BASH_REMATCH[2]}
  cleartext=${BASH_REMATCH[3]} missing=${BASH_REMATCH[4]}
  if [[ $total == 0 ]]; then
    echo 'No runtime connection was visible in the JDBC pool.' >&2
    return 1
  fi
  if [[ $encrypted != "$total" || $cleartext != 0 || $missing != 0 ]]; then
    printf 'JDBC pool TLS failed: total=%s encrypted=%s cleartext=%s unknown=%s.\n' \
      "$total" "$encrypted" "$cleartext" "$missing" >&2
    return 1
  fi
  printf 'JDBC pool TLS verified for %s runtime connection(s).\n' "$total"
}

cleanup_scope() {
  local name owned rc=0
  for name in "$app" "$network-runtime-check" "$network-cli" "$postgres" "$tls_job"; do
    owned=$(d container ls -aq --filter "name=^/$name$" --filter "label=$label") || { rc=1; continue; }
    if [[ -n $owned ]]; then
      [[ $owned =~ ^[0-9a-f]{12,64}$ ]] && d container rm -fv "$owned" >/dev/null || rc=1
    fi
  done
  owned=$(d network ls -q --filter "name=^$network$" --filter "label=$label") || rc=1
  if [[ -n $owned ]]; then
    [[ $owned =~ ^[0-9a-f]{12,64}$ ]] && d network rm "$owned" >/dev/null || rc=1
  fi
  require_empty_name container -aq --filter "label=$label" || rc=1
  require_empty_name network -q --filter "label=$label" || rc=1
  return "$rc"
}

# No Docker command is executed by callers sourcing these functions for pure tests.
[[ ${BASH_SOURCE[0]} == "$0" ]] || return 0
set +x
umask 077

image="${1:?Usage: smoke-integrated-image.sh IMAGE [--local AUTHORITY_REFERENCE]}"
mode=hosted
authority="${IDENTIPAT_CI_SMOKE_AUTHORITY:-}"
if [[ ${2:-} == --local && $# == 3 ]]; then
  mode=local
  authority=$3
elif [[ $# != 1 ]]; then
  exit 2
fi
require_smoke_authority "$mode" "$authority" || {
  echo 'V18 smoke requires approved synthetic authority and an eligible runner.' >&2
  exit 1
}
[[ $(uname -s) == Linux && -z ${DOCKER_HOST:-} && -z ${DOCKER_CONTEXT:-} && -S /var/run/docker.sock ]]
for tool in docker jq openssl pwsh sha256sum timeout; do command -v "$tool" >/dev/null; done
repo="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
d() { docker --host unix:///var/run/docker.sock "$@"; }
[[ $(d info --format '{{.OSType}}') == linux ]]
app_image=$(d image inspect --format '{{.Id}}' "$image")
pg_image=$(d image inspect --format '{{.Id}}' docker.io/library/postgres:16)
[[ $app_image =~ ^sha256:[0-9a-f]{64}$ && $pg_image =~ ^sha256:[0-9a-f]{64}$ ]]
d image inspect --format '{{json .Config.Env}}' "$pg_image" |
  jq -e '([.[] | select(startswith("PG_MAJOR="))] == ["PG_MAJOR=16"]) and
         ([.[] | select(startswith("PG_VERSION="))] | length == 1 and (.[0] | test("^PG_VERSION=16\\.[0-9]+")))' >/dev/null

operation=$(cat /proc/sys/kernel/random/uuid)
suffix="${GITHUB_RUN_ID:-local}-${GITHUB_RUN_ATTEMPT:-1}-${operation:0:12}"
network="identipat-ci-v18-$suffix"
postgres="$network-pg"
app="$network-app"
tls_job="$network-tls"
db=identipat_ci_v18
pg_host=pg-ci
label="identipat.ci.operation=$operation"
ref="$authority/$operation"
stage=preflight
if [[ $mode == local ]]; then
  echo "Local isolated smoke: $network, one PG16, no host ports, private temporary custody."
  echo "Temporary helper and image containers use only that scope. Type $operation to authorize setup."
  read -r confirmation
  [[ $confirmation == "$operation" ]]
fi

# Never adopt names, even if an existing resource happens to carry a matching prefix.
require_empty_name network -q --filter "name=^$network$"
for name in "$postgres" "$app" "$tls_job" "$network-cli" "$network-runtime-check"; do
  require_empty_name container -aq --filter "name=^/$name$"
done
work=$(mktemp -d "${RUNNER_TEMP:-/tmp}/identipat-ci-v18.XXXXXXXX")
cleanup() {
  local status=$? rc=0
  trap - EXIT
  if (( status != 0 )); then
    echo "V18 smoke stopped at stage: $stage" >&2
    if [[ $(d container inspect --format '{{index .Config.Labels "identipat.ci.operation"}}' "$app" 2>/dev/null) == "$operation" ]]; then
      d container inspect --format 'App state={{.State.Status}} exit={{.State.ExitCode}}' "$app" >&2 || rc=1
      if ! d container logs --tail 200 "$app" 2>&1 | redact_runtime_diagnostics >&2; then
        echo 'Could not collect redacted runtime diagnostics.' >&2
      fi
    fi
  fi
  cleanup_scope || rc=1
  rm -rf -- "$work" || rc=1
  if (( rc != 0 )); then echo 'Scoped cleanup incomplete; inspect only the named/labelled CI resources.' >&2; fi
  if (( status != 0 )); then exit "$status"; fi
  exit "$rc"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

stage=tls
mkdir "$work"/{public,approved,pg-tls,runtime}
mkdir "$work/public/.postgresql"
chmod 0755 "$work"/{public,public/.postgresql,runtime}
# Generate in the helper's tmpfs and transfer through private custody to PostgreSQL.
d run -d --pull never --network none --name "$tls_job" --label "$label" \
  --tmpfs /keys:mode=0700 --tmpfs /var/lib/postgresql/data --entrypoint sleep "$pg_image" 120 >/dev/null
d exec "$tls_job" openssl req -x509 -newkey rsa:2048 -sha256 -nodes -days 1 \
  -subj "/CN=$pg_host" -addext "subjectAltName=DNS:$pg_host" \
  -keyout /keys/server.key -out /keys/server.crt >/dev/null 2>&1
d exec "$tls_job" openssl x509 -in /keys/server.crt -noout -checkend 600 -checkhost "$pg_host" >/dev/null
transfer_tls_material "$tls_job" "$work"
d rm -fv "$tls_job" >/dev/null

stage=postgres
d network create --internal --label "$label" "$network" >/dev/null
control_password=$(openssl rand -hex 24)
owner_password=$(openssl rand -hex 24)
runtime_password=$(openssl rand -hex 24)
admin_password=$(openssl rand -hex 24)
printf '%s' "$control_password" > "$work/pg-tls/control"
chmod 0444 "$work/pg-tls/control"
chmod 0755 "$work/pg-tls"
# Copy the key as root inside the container and let PostgreSQL read only its own copy.
d run -d --pull never --name "$postgres" --label "$label" --network "$network" --network-alias "$pg_host" \
  --tmpfs /var/lib/postgresql/data --tmpfs /keys:mode=0755 \
  --mount "type=bind,source=$work/pg-tls,target=/run/setup,readonly" \
  -e POSTGRES_USER=ci_control -e POSTGRES_DB=postgres -e POSTGRES_PASSWORD_FILE=/run/setup/control \
  -e POSTGRES_INITDB_ARGS=--auth=scram-sha-256 --entrypoint sh "$pg_image" -ec \
  'install -o postgres -g postgres -m 0600 /run/setup/server.key /keys/server.key
   install -o postgres -g postgres -m 0644 /run/setup/server.crt /keys/server.crt
   exec docker-entrypoint.sh postgres -p 5432 -c ssl=on -c ssl_cert_file=/keys/server.crt -c ssl_key_file=/keys/server.key' >/dev/null

pg() {
  local role=$1 password=$2 database=$3 sql=$4 continuation=${5:-}
  printf '%s\n%s' "$password" "$continuation" |
    d exec -i "$postgres" sh -ec 'IFS= read -r PGPASSWORD; export PGPASSWORD
      export PGSSLMODE=verify-full PGSSLROOTCERT=/keys/server.crt PGCONNECT_TIMEOUT=5 PGOPTIONS="-c statement_timeout=15000"
      exec psql -XAwqt -v ON_ERROR_STOP=1 -h pg-ci -p 5432 "$@"' pg -U "$role" -d "$database" -c "$sql"
}
observation=''
for _ in {1..30}; do
  if observation=$(pg ci_control "$control_password" postgres "select inet_server_addr()::text || '|' || inet_server_port() from pg_stat_ssl where pid=pg_backend_pid() and ssl and session_user=current_user and current_user='ci_control' and current_setting('server_version_num')::int between 160000 and 169999 and not pg_is_in_recovery()" 2>/dev/null) && [[ -n $observation ]]; then break; fi
  sleep 1
done
address=$(pg_observed_address "$observation")
verify_scope() {
  [[ $(d network inspect --format '{{.Internal}}|{{index .Labels "identipat.ci.operation"}}' "$network") == "true|$operation" ]]
  [[ $(d container inspect --format '{{.Image}}|{{index .Config.Labels "identipat.ci.operation"}}|{{len .HostConfig.PortBindings}}' "$postgres") == "$pg_image|$operation|0" ]]
  [[ $(d container inspect --format "{{len .NetworkSettings.Networks}}|{{(index .NetworkSettings.Networks \"$network\").IPAddress}}" "$postgres") == "1|${address%/32}" ]]
}
verify_scope
[[ $(pg ci_control "$control_password" postgres "select count(*) from pg_roles where rolname='ci_control' and rolsuper") == 1 ]]
pg ci_control "$control_password" postgres 'create role ci_owner login noinherit; create role ci_runtime login noinherit;' >/dev/null
pg ci_control "$control_password" postgres '\password ci_owner' "$(printf '%s\n%s\n' "$owner_password" "$owner_password")"$'\n' >/dev/null 2>&1
pg ci_control "$control_password" postgres '\password ci_runtime' "$(printf '%s\n%s\n' "$runtime_password" "$runtime_password")"$'\n' >/dev/null 2>&1
[[ $(pg ci_control "$control_password" postgres "select count(*) from pg_roles r where rolname in ('ci_owner','ci_runtime') and rolcanlogin and not (rolsuper or rolcreatedb or rolcreaterole or rolreplication or rolbypassrls or rolinherit) and not exists (select 1 from pg_auth_members m where m.member=r.oid)") == 2 ]]
[[ $(pg ci_owner "$owner_password" postgres 'select session_user') == ci_owner ]]
[[ $(pg ci_runtime "$runtime_password" postgres 'select session_user') == ci_runtime ]]

proposal() { jq -cn "$@" ; }
target_json() {
  proposal --arg op "$operation" --arg ref "$ref" --arg address "$address" \
    '{environment:"E_ISOLATED",host:"pg-ci",port:5432,database:"identipat_ci_v18",maintenanceDatabase:"postgres",controlRole:"ci_control",migratorRole:"ci_owner",runtimeRole:"ci_runtime",operationId:$op,approvalReference:$ref,expectedServerAddress:$address}'
}
manifest_json() {
  proposal --arg op "$operation" --arg ref "$ref" --slurpfile fixture "$work/fixture.json" \
    '$fixture[0] | {operationId:$op,environment:"E_ISOLATED",approvalReference:$ref,sourceReference:"CI_V18_SYNTHETIC",sourceVersion,fixture:true,guides,disclaimer,legal,admin}'
}
open_json() {
  proposal --arg op "$operation" --arg ref "$ref/open" --arg address "$address" --argjson oid "$oid" --arg sha "$manifest_sha" \
    '{operationId:$op,environment:"E_ISOLATED",database:"identipat_ci_v18",oid:$oid,address:$address,port:5432,runtimeRole:"ci_runtime",bootstrapManifestSha256:$sha,approvalReference:$ref}'
}
db_value() { pg ci_owner "$owner_password" "$db" "$1"; }
verify_closed() {
  [[ $(db_value "select oid || '|' || has_database_privilege('ci_runtime',current_database(),'CONNECT')::text from pg_database where datname=current_database()") == "$oid|false" ]]
  [[ $(db_value "select (count(*)=18 and count(distinct version)=18 and bool_and(success and version::int between 1 and 18))::text from public.flyway_schema_history") == true ]]
  [[ $(db_value "select count(*) from pg_tables where schemaname='USR_IDENTIPAT_IA'") == 19 ]]
}
verify_rows() {
  local mode=$1 table count expected
  local tables
  tables=$(db_value "select tablename from pg_tables where schemaname='USR_IDENTIPAT_IA' order by tablename")
  while IFS= read -r table; do
    [[ $table =~ ^[A-Z0-9_]+$ ]]
    expected=0
    if [[ $mode == seeded ]]; then
      case "$table" in
        TG_CONTADOR_VERSION_GUIA|TC_GUIA_PROTECCION) expected=7 ;;
        TG_AVISO_REPORTE|TH_DOCUMENTO_LEGAL|TG_DOCUMENTO_LEGAL|TM_USUARIO) expected=1 ;;
      esac
    fi
    count=$(db_value "select count(*) from \"USR_IDENTIPAT_IA\".\"$table\"")
    [[ $count == "$expected" ]] || return 1
  done <<< "$tables"
}
approve() {
  local phase=$1 path=$2 reviewed sha
  verify_scope
  case "$phase" in
    target)
      [[ $(pg ci_control "$control_password" postgres "select count(*) from pg_database where datname='identipat_ci_v18'") == 0 ]]
      cmp -s "$path" <(target_json) ;;
    manifest) verify_closed; verify_rows empty; cmp -s "$path" <(manifest_json) ;;
    open) verify_closed; verify_rows seeded; cmp -s "$path" <(open_json) ;;
    *) return 1 ;;
  esac
  sha=$(digest "$path")
  if [[ $mode == local ]]; then
    echo "Approve $phase for $db, operation $operation, OID ${oid:-pending}, SHA-256 $sha" >&2
    read -r reviewed
    require_digest "$path" "$reviewed"
  else
    # The registered repository policy delegates approval only after these observations.
    reviewed=$sha
  fi
  require_digest "$path" "$reviewed"
  (set -o noclobber; printf '%s\n' "$reviewed" > "$work/approved/$phase.sha256")
  echo "V18 smoke: $phase verified and authorized under the configured synthetic policy." >&2
  printf '%s\n' "$reviewed"
}
cli() {
  local action=$1
  shift
  # The container's CLI is loaded from the exact built Spring Boot JAR via PropertiesLauncher.
  timeout --foreground 240s docker --host unix:///var/run/docker.sock \
    run --rm --pull never --network "$network" --name "$network-cli" --label "$label" \
    --entrypoint java --mount "type=bind,source=$work/public,target=/run/ci,readonly" \
    --mount "type=bind,source=$work/receipt,target=/run/receipt" \
    -e IDENTIPAT_APPROVED_TARGET_SHA256 -e IDENTIPAT_CONTROL_PASSWORD -e IDENTIPAT_MIGRATOR_PASSWORD \
    -e IDENTIPAT_APPROVED_MANIFEST_SHA256 -e IDENTIPAT_ADMIN_PASSWORD -e IDENTIPAT_APPROVED_OPEN_SHA256 \
    "$app_image" -Duser.home=/run/ci -Dloader.main=com.mnk.identipatia.provisioning.ProvisioningCli \
    -cp /app/app.jar org.springframework.boot.loader.launch.PropertiesLauncher "$action" "$@" >/dev/null 2>&1
}

stage=create
mkdir "$work/receipt"
# Container UID 10001 can write the receipt. The host parent is private.
chmod 0777 "$work/receipt"
target_json > "$work/public/target.json"
target_sha=$(approve target "$work/public/target.json")
chmod 0444 "$work/public/target.json"
require_digest "$work/public/target.json" "$(cat "$work/approved/target.sha256")"
IDENTIPAT_APPROVED_TARGET_SHA256=$target_sha IDENTIPAT_CONTROL_PASSWORD=$control_password IDENTIPAT_MIGRATOR_PASSWORD=$owner_password \
  cli create /run/ci/target.json /run/receipt/receipt.json
receipt="$work/receipt/receipt.json"
oid=$(db_value 'select oid from pg_database where datname=current_database()')
[[ $oid =~ ^[1-9][0-9]*$ ]]
jq -e --arg op "$operation" --arg address "$address" --argjson oid "$oid" \
  '.operationId==$op and .oid==$oid and .environment=="E_ISOLATED" and .database=="identipat_ci_v18" and .address==$address and .port==5432' "$receipt" >/dev/null
verify_closed

stage=bootstrap
pwsh -NoProfile -File "$repo/scripts/e-fixture-build.ps1" -OutputPath "$work/fixture.json" >/dev/null
manifest_json > "$work/public/manifest.json"
manifest_sha=$(approve manifest "$work/public/manifest.json")
chmod 0444 "$work/public/manifest.json"
require_digest "$work/public/target.json" "$target_sha"
require_digest "$work/public/manifest.json" "$manifest_sha"
IDENTIPAT_APPROVED_TARGET_SHA256=$target_sha IDENTIPAT_MIGRATOR_PASSWORD=$owner_password \
  IDENTIPAT_APPROVED_MANIFEST_SHA256=$manifest_sha IDENTIPAT_ADMIN_PASSWORD=$admin_password \
  cli bootstrap /run/ci/target.json /run/receipt/receipt.json /run/ci/manifest.json
require_digest "$work/public/target.json" "$target_sha"
IDENTIPAT_APPROVED_TARGET_SHA256=$target_sha IDENTIPAT_MIGRATOR_PASSWORD=$owner_password \
  cli prepare-permissions /run/ci/target.json /run/receipt/receipt.json

stage=open
open_json > "$work/public/open.json"
open_sha=$(approve open "$work/public/open.json")
chmod 0444 "$work/public/open.json"
require_digest "$work/public/target.json" "$target_sha"
require_digest "$work/public/manifest.json" "$manifest_sha"
require_digest "$work/public/open.json" "$(cat "$work/approved/open.sha256")"
IDENTIPAT_APPROVED_TARGET_SHA256=$target_sha IDENTIPAT_MIGRATOR_PASSWORD=$owner_password \
  IDENTIPAT_APPROVED_MANIFEST_SHA256=$manifest_sha IDENTIPAT_ADMIN_PASSWORD=$admin_password IDENTIPAT_APPROVED_OPEN_SHA256=$open_sha \
  cli open /run/ci/target.json /run/receipt/receipt.json /run/ci/open.json /run/ci/manifest.json
[[ $(pg ci_runtime "$runtime_password" "$db" "select session_user || '|' || ssl::text || '|' || has_database_privilege(current_user,current_database(),'TEMP')::text || '|' || has_database_privilege(current_user,current_database(),'CREATE')::text || '|' || has_schema_privilege(current_user,'USR_IDENTIPAT_IA','CREATE')::text from pg_stat_ssl where pid=pg_backend_pid()") == 'ci_runtime|true|false|false|false' ]]

stage=runtime-inputs
echo 'Checking runtime inputs and their readability as the application user.'
printf '%s' "$runtime_password" > "$work/runtime/DB_PASSWORD"
openssl rand -hex 32 | tr -d '\n' > "$work/runtime/JWT_SECRET"
openssl rand -hex 32 | tr -d '\n' > "$work/runtime/ANALYSIS_IDEMPOTENCY_HMAC_SECRET"
openssl rand -base64 32 | tr -d '\n' > "$work/runtime/STANDARD_SESSION_PEPPER"
chmod 0444 "$work/runtime/"*
# Share the same read-only mounts for the file probe and Spring Boot.
prepare_app_trust "$work"
runtime_mounts=(
  --mount "type=bind,source=$work/app-trust,target=/run/ci,readonly"
  --mount "type=bind,source=$work/runtime,target=/run/runtime,readonly"
)
check_runtime_inputs "$app_image" "${runtime_mounts[@]}"
stage=spring-boot-start
echo 'Starting the Spring Boot container with the prod profile.'
d run -d --pull never --name "$app" --label "$label" --network "$network" "${runtime_mounts[@]}" \
  -e SPRING_PROFILES_ACTIVE=prod -e SPRING_CONFIG_IMPORT=configtree:/run/runtime/ \
  -e "DB_URL=jdbc:postgresql://pg-ci:5432/$db?sslmode=verify-full&sslrootcert=/run/ci/ca.crt&targetServerType=primary" \
  -e DB_USER=ci_runtime -e IDENTIPAT_ENV=E_ISOLATED -e IDENTIPAT_OPEN_AUTH_PATH=/run/ci/open.json \
  -e "IDENTIPAT_OPEN_AUTH_SHA256=$open_sha" \
  -e IDENTIPAT_AI_ENABLED=false -e IDENTIPAT_AI_PROVIDER=openai -e ANALYSIS_WORKER_ENABLED=false \
  -e PREPROCESSING_SERVICE_BASE_URL=http://127.0.0.1:8090 -e CORS_ALLOWED_ORIGINS=http://127.0.0.1 "$app_image" >/dev/null
http() { d exec "$app" curl --max-time 5 --silent --show-error "$@"; }
base=http://127.0.0.1:8082
response=/tmp/ci-smoke-response
headers=/tmp/ci-smoke-headers

stage=http-readiness
echo 'Waiting for Spring Boot to respond over HTTP.'
wait_for_app_http 60

stage=legal-document
echo 'Checking the public legal-document response status.'
expect_http_status /legal-document 200 --output "$response" --dump-header "$headers"

stage=legal-json
echo 'Validating the legal JSON against the approved synthetic manifest.'
d exec "$app" grep -Eiq '^Content-Type: application/json([[:space:];]|$)' "$headers"
d exec "$app" cat "$response" > "$work/legal.json"
check_legal_json "$work/legal.json" "$work/public/manifest.json"

stage=jdbc-pool-tls
echo 'Checking TLS on runtime JDBC connections.'
check_runtime_pool_tls

stage=spa-root
echo 'Checking the Angular index at the root route.'
expect_http_status / 200 --output "$response" --dump-header "$headers"
d exec "$app" grep -Eiq '^Content-Type: text/html([[:space:];]|$)' "$headers"
d exec "$app" cat "$response" > "$work/index"
grep -Fq '<base href="/">' "$work/index"

stage=spa-asset
echo 'Checking a generated Angular asset and its media type.'
asset=$(grep -Eo '(src|href)="[^"]+\.(js|css)"' "$work/index" | sed -n '1p' | cut -d '"' -f 2)
[[ $asset =~ ^[A-Za-z0-9._/-]+\.(js|css)$ && $asset != *..* && $asset != //* ]]
case "$asset" in
  *.js) asset_type='(text/javascript|application/javascript)' ;;
  *.css) asset_type='text/css' ;;
esac
expect_http_status "/${asset#/}" 200 --output /dev/null --dump-header "$headers"
d exec "$app" grep -Eiq "^Content-Type: $asset_type([[:space:];]|$)" "$headers"

stage=spa-client-route
echo 'Checking direct navigation to the Angular legal route.'
expect_http_status /terminos-y-privacidad 200 --output "$response" --dump-header "$headers"
d exec "$app" grep -Eiq '^Content-Type: text/html([[:space:];]|$)' "$headers"
d exec "$app" cat "$response" > "$work/spa"
cmp -s "$work/index" "$work/spa"

stage=api-404
echo 'Checking a JSON 404 on an unknown API route.'
expect_http_status /analyses/not-an-endpoint/extra 404 --output "$response" --dump-header "$headers"
d exec "$app" grep -Eiq '^Content-Type: application/json([[:space:];]|$)' "$headers"
d exec "$app" cat "$response" > "$work/api-404.json"
check_api_404_json "$work/api-404.json"

stage=admin-protected
echo 'Checking that an anonymous request to an ADMIN route receives 401.'
expect_http_status /admin/not-an-endpoint 401 --output /dev/null

stage=runtime-toolchain
echo 'Checking that build tools are absent from the integrated image.'
d exec "$app" sh -ec '! command -v node && ! command -v npm && ! command -v mvn && ! command -v python && ! command -v python3 && ! test -e /workspace/backend/mvnw'
echo 'V18 integrated image smoke passed: D.4, RuntimeGate, JDBC TLS, SPA and protected routes.'
