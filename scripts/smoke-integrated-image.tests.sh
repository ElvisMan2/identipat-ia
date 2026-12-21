#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
source ./smoke-integrated-image.sh

reject() { if "$@"; then echo 'Expected rejection' >&2; exit 1; fi; }

reject require_smoke_authority hosted '' 2>/dev/null
export GITHUB_ACTIONS=true RUNNER_ENVIRONMENT=github-hosted RUNNER_OS=Linux
export GITHUB_RUN_ID=1 GITHUB_RUN_ATTEMPT=1 GITHUB_EVENT_NAME=pull_request
require_smoke_authority hosted 'v18-ci-v1/fixture-record'
reject env RUNNER_ENVIRONMENT=self-hosted bash -c 'source ./smoke-integrated-image.sh; require_smoke_authority hosted v18-ci-v1/fixture-record'
reject env GITHUB_EVENT_NAME=pull_request_target bash -c 'source ./smoke-integrated-image.sh; require_smoke_authority hosted v18-ci-v1/fixture-record'
reject env IDENTIPAT_CI_SMOKE_AUTHORITY= bash ./smoke-integrated-image.sh fixture-image 2>/dev/null
[[ $(pg_observed_address '172.20.0.2/32|5432') == '172.20.0.2/32' ]]
reject pg_observed_address '172.20.0.2/32|55434'
reject pg_observed_address '172.20.0.256/32|5432'
reject pg_observed_address '172.20.0.2/24|5432'

document=$(mktemp)
operations=$(mktemp)
trap 'rm -f -- "$document" "$operations"' EXIT
printf '%s\n' '{"fixture":true}' > "$document"
approved=$(digest "$document")
require_digest "$document" "$approved"
printf '\n' >> "$document"
reject require_digest "$document" "$approved"

network=ci-fixture
app="$network-app"
postgres="$network-pg"
tls_job="$network-tls"
label=identipat.ci.operation=fictional
d() {
  case "$*" in
    "container ls -aq --filter name=^/$app\$ --filter label=$label") echo aaaaaaaaaaaa ;;
    "network ls -q --filter name=^$network\$ --filter label=$label") echo bbbbbbbbbbbb ;;
    "container ls -aq --filter name=^/"*" --filter label=$label"|\
    "container ls -aq --filter label=$label"|"network ls -q --filter label=$label") ;;
    'container rm -fv aaaaaaaaaaaa'|'network rm bbbbbbbbbbbb') printf '%s\n' "$*" >> "$operations" ;;
    *) return 2 ;;
  esac
}
cleanup_scope
[[ $(cat "$operations") == $'container rm -fv aaaaaaaaaaaa\nnetwork rm bbbbbbbbbbbb' ]]
d() { return 1; }
reject require_empty_name network -q --filter 'name=collision'
reject cleanup_scope

(
  control_password=fixture-only db=fixture-db
  pg() {
    [[ $1 == ci_control && $2 == "$control_password" && $3 == "$db" ]] || return 2
    [[ $4 == *'from pg_catalog.pg_stat_activity a'* &&
       $4 == *'left join pg_catalog.pg_stat_ssl s using (pid)'* &&
       $4 == *"a.usename = 'ci_runtime' and a.datname = current_database()"* &&
       $4 == *'where s.ssl is true'* && $4 == *'where s.ssl is false'* &&
       $4 == *'where s.ssl is null'* ]] || return 2
    printf '%s\n' "$observation"
  }
  observation='1|1|0|0'
  check_runtime_pool_tls >/dev/null
  observation='3|3|0|0'
  [[ $(check_runtime_pool_tls) == 'JDBC pool TLS verified for 3 runtime connection(s).' ]]
  observation='0|0|0|0'
  reject check_runtime_pool_tls 2> "$operations"
  grep -Fq 'No runtime connection' "$operations"
  observation='2|1|1|0'
  reject check_runtime_pool_tls 2> "$operations"
  grep -Fq 'cleartext=1' "$operations"
  observation='2|1|0|1'
  reject check_runtime_pool_tls 2> "$operations"
  grep -Fq 'unknown=1' "$operations"
  observation='1|0|0|1'
  reject check_runtime_pool_tls 2>/dev/null
  for observation in '' '1|NULL|0|0' '1|0|0|0' $'1|1|0|0\n2|2|0|0'; do
    reject check_runtime_pool_tls 2>/dev/null
  done
  pg() { echo 'synthetic private connection detail' >&2; return 1; }
  reject check_runtime_pool_tls 2> "$operations"
  grep -Fxq 'Could not query JDBC pool TLS using the synthetic CI observer.' "$operations"
  reject grep -Fq 'synthetic private connection detail' "$operations"
)

(
  base=http://127.0.0.1:8082
  http() { [[ ${!#} == "$base$route" ]] || return 2; printf '%s' "$http_status"; }
  d() { printf '%s\n' "$running"; }
  route=/legal-document http_status=404 stage=http-readiness
  wait_for_app_http 1
  reject expect_http_status "$route" 200 --output /dev/null 2> "$operations"
  grep -Fxq 'Unexpected HTTP status: expected 200, got 404.' "$operations"
  http_status=200
  expect_http_status "$route" 200 --output /dev/null
  route=/analyses/not-an-endpoint/extra http_status=404
  expect_http_status "$route" 404 --output /dev/null
  route=/admin/not-an-endpoint http_status=401
  expect_http_status "$route" 401 --output /dev/null

  route=/legal-document http_status=000 running=true
  reject wait_for_app_http 1 2> "$operations"
  [[ $stage == http-readiness ]]
  grep -Fq 'HTTP readiness timed out' "$operations"
  running=false
  reject wait_for_app_http 1 2> "$operations"
  [[ $stage == spring-boot-start ]]
  grep -Fq 'Spring Boot container stopped' "$operations"
  http_status='synthetic private response detail'
  reject expect_http_status "$route" 200 2> "$operations"
  grep -Fxq 'HTTP probe did not return a valid status.' "$operations"
  reject grep -Fq 'synthetic private response detail' "$operations"
)

if command -v jq >/dev/null; then
  printf '%s\n' '{"legal":{"id":"00000000-0000-4000-8000-000000000001","title":"Fixture","html":"<p>Fixture</p>","sha256":"fixture-digest"}}' > "$document"
  legal_response='{"documentId":"00000000-0000-4000-8000-000000000001","title":"Fixture","contentHtml":"<p>Fixture</p>","contentHash":"fixture-digest","updatedAt":"2026-01-01T00:00:00Z"}'
  printf '%s\n' "$legal_response" > "$operations"
  check_legal_json "$operations" "$document"
  for bad_response in '{}' '<html>Fixture</html>' "${legal_response/fixture-digest/wrong}" \
    "${legal_response/\"2026-01-01T00:00:00Z\"/null}" "$legal_response $legal_response"; do
    printf '%s\n' "$bad_response" > "$operations"
    reject check_legal_json "$operations" "$document"
  done
  printf '%s\n' '{"status":404,"message":"Fixture"}' > "$operations"
  check_api_404_json "$operations"
  for bad_response in '<app-root></app-root>' '{"status":500}' '{"status":"404"}'; do
    printf '%s\n' "$bad_response" > "$operations"
    reject check_api_404_json "$operations"
  done
else
  echo 'Skipping JSON response fixtures because jq is unavailable.'
fi

# Use real OpenSSL PEM fixtures and a simulated Docker exec. No Docker resources are needed.
(
  umask 077
  tls_fixture=$(mktemp -d)
  cleanup_tls_fixture() {
    local case_dir
    rm -f -- "$tls_fixture/"{source.crt,source.key,other.key}
    for case_dir in "$tls_fixture/"{valid,empty,mismatch,failed}; do
      rm -f -- "$case_dir/public/"{ca.crt,.postgresql/root.crt} "$case_dir/pg-tls/"{server.crt,server.key}
      rmdir -- "$case_dir/public/.postgresql" "$case_dir/public" "$case_dir/pg-tls" "$case_dir"
    done
    rmdir -- "$tls_fixture"
  }
  trap cleanup_tls_fixture EXIT
  for scenario in valid empty mismatch failed; do
    mkdir -p "$tls_fixture/$scenario/public/.postgresql" "$tls_fixture/$scenario/pg-tls"
  done
  MSYS2_ARG_CONV_EXCL='/CN=' openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=fixture \
    -keyout "$tls_fixture/source.key" -out "$tls_fixture/source.crt" >/dev/null 2>&1
  openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$tls_fixture/other.key" >/dev/null 2>&1

  d() {
    case "$*" in
      'exec fixture-helper cat /keys/server.crt') cat "$tls_fixture/source.crt" ;;
      'exec fixture-helper cat /keys/server.key')
        case "$scenario" in
          valid) cat "$tls_fixture/source.key" ;;
          empty) ;;
          mismatch) cat "$tls_fixture/other.key" ;;
          failed) return 1 ;;
        esac ;;
      *) return 2 ;;
    esac
  }

  scenario=valid
  dest="$tls_fixture/$scenario"
  output=$(transfer_tls_material fixture-helper "$dest" 2>&1)
  [[ -z $output ]]
  cmp -s "$tls_fixture/source.key" "$dest/pg-tls/server.key"
  for certificate in "$dest/public/"{ca.crt,.postgresql/root.crt} "$dest/pg-tls/server.crt"; do
    cmp -s "$tls_fixture/source.crt" "$certificate"
  done
  if [[ $(uname -s) == Linux ]]; then
    [[ $(stat -c '%a' "$dest/pg-tls/server.key") == 400 ]]
  fi
  reject transfer_tls_material fixture-helper "$dest" 2>/dev/null
  cmp -s "$tls_fixture/source.key" "$dest/pg-tls/server.key"

  for scenario in empty mismatch failed; do
    dest="$tls_fixture/$scenario"
    if output=$(transfer_tls_material fixture-helper "$dest" 2>&1); then
      echo 'Expected TLS transfer rejection' >&2
      exit 1
    fi
    [[ ! -e $dest/pg-tls/server.crt ]]
    case "$scenario" in
      mismatch) [[ $output == 'Transferred TLS certificate and private key do not match.' ]] ;;
      *) [[ $output == 'TLS material transfer failed or returned an empty file.' ]] ;;
    esac
  done
)
(
  umask 077
  fixture=$(mktemp -d)
  trap 'rm -f -- "$fixture/"{original-copy,public/open.json,public/ca.crt,app-trust/open.json,app-trust/ca.crt,runtime/DB_PASSWORD,runtime/JWT_SECRET,runtime/ANALYSIS_IDEMPOTENCY_HMAC_SECRET,runtime/STANDARD_SESSION_PEPPER}; rmdir -- "$fixture/"{public,app-trust,runtime} "$fixture"' EXIT
  mkdir "$fixture/"{public,runtime}
  printf 'synthetic\n' > "$fixture/public/open.json"
  printf 'synthetic CA\n' > "$fixture/public/ca.crt"
  chmod 0444 "$fixture/public/"{open.json,ca.crt}
  cp -- "$fixture/public/open.json" "$fixture/original-copy"
  prepare_app_trust "$fixture"
  cmp -s "$fixture/public/open.json" "$fixture/app-trust/open.json"
  cmp -s "$fixture/public/ca.crt" "$fixture/app-trust/ca.crt"
  if [[ $(uname -s) == Linux ]]; then
    [[ $(stat -c '%a' "$fixture/original-copy") == 400 ]]
    [[ $(stat -c '%a' "$fixture/app-trust/open.json") == 444 ]]
    [[ $(stat -c '%a' "$fixture/app-trust/ca.crt") == 444 ]]
    [[ $(stat -c '%a' "$fixture") == 700 ]]
    echo 'POSIX modes verified: original copy 0400; corrected trust inputs 0444; custody 0700.'
  fi
  for name in DB_PASSWORD JWT_SECRET ANALYSIS_IDEMPOTENCY_HMAC_SECRET STANDARD_SESSION_PEPPER; do
    printf 'synthetic\n' > "$fixture/runtime/$name"
  done
  mock_uid=10001
  d() {
    [[ $1 == run && $* == *'--network none'* && $* != *'--user'* ]]
    [[ $* == *'target=/run/ci,readonly'* && $* == *'target=/run/runtime,readonly'* ]]
    while [[ $1 != --entrypoint ]]; do shift; done
    [[ $2 == sh && $3 == fixture-image && $4 == -ec ]]
    local script=$5 arg
    shift 6
    [[ $# == 6 ]]
    local translated=()
    for arg do
      case "$arg" in
        /run/ci/*) translated+=("$fixture/app-trust/${arg##*/}") ;;
        /run/runtime/*) translated+=("$fixture/runtime/${arg##*/}") ;;
        *) return 2 ;;
      esac
    done
    bash -ec "id() { printf '%s\n' $mock_uid; }; $script" runtime-check "${translated[@]}"
  }
  mounts=(
    --mount "type=bind,source=$fixture/app-trust,target=/run/ci,readonly"
    --mount "type=bind,source=$fixture/runtime,target=/run/runtime,readonly"
  )
  [[ -z $(check_runtime_inputs fixture-image "${mounts[@]}") ]]
  mock_uid=0
  reject check_runtime_inputs fixture-image "${mounts[@]}" 2>/dev/null
  mock_uid=10001
  : > "$fixture/runtime/JWT_SECRET"
  if diagnostic=$(check_runtime_inputs fixture-image "${mounts[@]}" 2>&1); then
    echo 'An empty runtime input should fail the probe.' >&2
    exit 1
  fi
  [[ $diagnostic == 'Missing, empty or unreadable runtime input: '*'/JWT_SECRET' ]]
)

diagnostic=$(redact_runtime_diagnostics <<'EOF'
java.lang.IllegalStateException: Operational startup denied
Caused by: java.nio.file.AccessDeniedException: /run/ci/open.json password=fixture-secret
Caused by: org.postgresql.util.PSQLException: password authentication failed for user fixture-user token=fixture-token
Caused by: java.lang.IllegalArgumentException: Could not resolve placeholder 'fixture-secret'
Unrelated line: -----BEGIN PRIVATE KEY-----
EOF
)
[[ $diagnostic == *'Runtime exception: java.nio.file.AccessDeniedException'* ]]
[[ $diagnostic == *'Runtime exception: org.postgresql.util.PSQLException'* ]]
[[ $diagnostic == *'A required Spring configuration property is missing.'* ]]
[[ $diagnostic != *'fixture-'* && $diagnostic != *'PRIVATE KEY'* && $diagnostic != *'/run/ci/'* ]]
echo 'Pure smoke checks passed: authority, TCP identity, tampering, cleanup, TLS transfer, runtime inputs, JDBC TLS, HTTP and redacted diagnostics.'
