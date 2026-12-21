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
echo 'Pure smoke checks passed: authority, TCP identity, tampering, and scoped cleanup.'
