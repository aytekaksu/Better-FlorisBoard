#!/bin/bash
# SPDX-License-Identifier: Apache-2.0

set -euo pipefail
export PATH=/usr/bin:/bin

wrapper="${1:-${BASH_SOURCE[0]%/*}/../run.sh}"
fixture="$(mktemp -d /tmp/fl-signing-context.XXXXXX)"
trap 'rm -r -- "$fixture"' EXIT
fixture="$(cd "$fixture" && pwd -P)"
context="$fixture/checkout"
outside="$fixture/checkout sibling"
mkdir -p "$context/gradle" "$context/utils/repr_build" "$outside" "$fixture/bin"
cp -- "$wrapper" "$context/utils/repr_build/run.sh"

for tool in awk grep realpath; do
  ln -s "$(command -v "$tool")" "$fixture/bin/$tool"
done
printf '%s\n' '#!/bin/bash' ': > "$DOCKER_CALLED"' \
  'if [ "$1" = run ]; then printf "%s\0" "$@" > "$DOCKER_ARGS"; fi' > "$fixture/bin/docker"
chmod +x "$fixture/bin/docker"

printf '%s\n' 'projectCompileSdk = "36"' 'cmdlineTools = "1"' \
  'cmdlineToolsChecksum = "fixture"' 'buildTools = "36.0.0"' 'jdk = "17"' \
  > "$context/gradle/tools.versions.toml"
printf '%s\n' 'synthetic data, not a signing key' > "$context/private-path fixture"
cp -- "$context/private-path fixture" "$outside/private-path fixture"
cp -- "$context/private-path fixture" "$outside/private-path:colon"
ln -s "$context/private-path fixture" "$outside/private-path points inside"
ln -s "$outside/private-path fixture" "$context/private-path points outside"
ln -s "$outside" "$context/private-path dir link"
ln -s "$outside/private-path fixture" "$outside/private-path alias"
ln -s "$outside/private-path:colon" "$outside/private-path malformed target"
ln -s "$outside/private-path absent" "$outside/private-path broken link"

invoke() {
  rm -f -- "$fixture/docker-called" "$fixture/docker-args"
  (cd "$context" && env -i PATH="$fixture/bin" \
    DOCKER_CALLED="$fixture/docker-called" DOCKER_ARGS="$fixture/docker-args" \
    "$@") > "$fixture/output" 2>&1
}

signed() {
  local path="$1"
  shift
  invoke FLSEC_SIGNING_ENABLED=1 "FLSEC_KEYFILE=$path" FLSEC_KEYALIAS=dummy-alias \
    FLSEC_KS_PASS=dummy-store-pass FLSEC_KEY_PASS=dummy-key-pass "$@" \
    "$BASH" utils/repr_build/run.sh interactive
}

failures=0
fail() {
  printf 'FAIL: %s (%s)\n' "$1" "$2" >&2
  failures=$((failures + 1))
}

reject() {
  local name="$1" output
  shift
  if "$@"; then
    fail "$name" 'wrapper accepted the configuration'
  fi
  if [ -e "$fixture/docker-called" ]; then
    fail "$name" 'Docker was called'
  fi
  output="$(< "$fixture/output")"
  if [[ "$output" != *fatal:* || "$output" != *FLSEC_* ]]; then
    fail "$name" 'missing signing diagnostic'
  elif [[ "$output" == *"$fixture"* || "$output" == *private-path* || "$output" == *dummy-* ]]; then
    fail "$name" 'diagnostic echoed a configured value'
  fi
}

check_run() {
  local name="$1" target="${2:-}" arg flag actual expected
  local -a signing_args=()
  if [ ! -f "$fixture/docker-args" ]; then
    fail "$name" 'Docker run was not called'
    return
  fi
  while IFS= read -r -d '' arg; do
    case "${arg%%=*}" in
      -e|--env) flag=env ;;
      -v|--volume) flag=volume ;;
      *) continue ;;
    esac
    case "$arg" in
      *=*) arg="${arg#*=}" ;;
      *) IFS= read -r -d '' arg || break ;;
    esac
    case "$flag:$arg" in
      env:FLSEC_*|volume:*:/home/runner/keystore.jks|volume:*:/home/runner/keystore.jks:*)
        signing_args+=("$flag:$arg") ;;
    esac
  done < "$fixture/docker-args"
  actual="$(printf '%s\n' "${signing_args[@]+${signing_args[@]}}" | LC_ALL=C sort)"
  expected=""
  if [ -n "$target" ]; then
    expected="$(printf '%s\n' env:FLSEC_SIGNING_ENABLED=1 env:FLSEC_KEYFILE=/home/runner/keystore.jks \
      env:FLSEC_KEYALIAS=dummy-alias env:FLSEC_KS_PASS=dummy-store-pass env:FLSEC_KEY_PASS=dummy-key-pass \
      "volume:$target:/home/runner/keystore.jks:ro" | LC_ALL=C sort)"
  fi
  if [ "$actual" != "$expected" ]; then
    fail "$name" 'unexpected signing environment or read-only mount'
  fi
}

accept_signed() {
  if signed "$2"; then
    check_run "$1" "$outside/private-path fixture"
  else
    fail "$1" 'wrapper rejected the configuration'
  fi
}

accept_unsigned() {
  local name="$1"
  shift
  if invoke "$@" "$BASH" utils/repr_build/run.sh interactive; then
    check_run "$name"
  else
    fail "$name" 'wrapper rejected the configuration'
  fi
}

reject 'in-context file, signing on' signed './private-path fixture'
reject 'in-context file, signing off' invoke FLSEC_SIGNING_ENABLED=0 \
  'FLSEC_KEYFILE=./private-path fixture' "$BASH" utils/repr_build/run.sh interactive
reject 'outside link to inside' signed "$outside/private-path points inside"
reject 'inside file link to outside' signed './private-path points outside'
reject 'inside directory link to outside' signed './private-path dir link/private-path fixture'
reject 'malformed configured path' signed "$outside/private-path:colon"
reject 'malformed resolved path' signed "$outside/private-path malformed target"
reject 'nonregular file' signed "$outside"
reject 'missing file' signed "$outside/private-path absent"
reject 'broken link' signed "$outside/private-path broken link"
reject 'missing signing path' signed ''
reject 'missing signing credential' signed "$outside/private-path fixture" FLSEC_KEY_PASS=

accept_signed 'external absolute file' "$outside/private-path fixture"
accept_signed 'external relative file' '../checkout sibling/private-path fixture'
accept_signed 'outside link to outside' "$outside/private-path alias"
accept_unsigned 'unsigned, external file configured' FLSEC_SIGNING_ENABLED=0 \
  "FLSEC_KEYFILE=$outside/private-path fixture"
accept_unsigned 'unsigned, no path configured'

[ "$failures" -eq 0 ] || exit 1
printf '%s\n' 'Signing-context checks passed (fake Docker only).'
