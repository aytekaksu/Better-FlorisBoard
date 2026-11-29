#!/bin/bash

IMAGE_NAME="fl-repr-build"
IMAGE_TAG="default"
IMAGE="$IMAGE_NAME:$IMAGE_TAG"

USER_NAME="runner"
REPO_MOUNT="/home/$USER_NAME/florisboard"
GRADLE_CACHE_VOLUME_NAME="fl-repr-build-gradle-cache"
GRADLE_CACHE_VOLUME_BIND="$GRADLE_CACHE_VOLUME_NAME:/home/$USER_NAME/.gradle"

read_property() {
  local version
  version="$(grep -w "$1" gradle/tools.versions.toml | awk -F'[="]' '{print $3}')"
  if [ -z "$version" ]; then
    version="$(grep "$1" gradle.properties | awk -F'[=]' '{print $2}')"
  fi
  if [ -z "$version" ]; then
    echo "fatal: $2 is empty, aborting"
    exit 1
  fi
  declare -g "$2"="$version"
  echo "$2 = $version"
}

in_build_context() {
  local path="${1:-/}"
  # Compare directory identity so alternate spellings do not bypass the check.
  while :; do
    [ "$path" -ef "$2" ] && return 0
    [ "$path" != / ] || return 1
    path="${path%/*}"
    path="${path:-/}"
  done
}

named_path_in_build_context() {
  local dir="" part
  local -a parts
  # Normalize dots without resolving away a link named inside the context.
  IFS=/ read -r -a parts <<< "$1"
  for part in "${parts[@]}"; do
    case "$part" in
      ''|.) ;;
      ..) dir="${dir%/*}" ;;
      *) dir="$dir/$part" ;;
    esac
  done
  in_build_context "$dir" "$2"
}

validate_signing_context() {
  if [ "${FLSEC_SIGNING_ENABLED:-}" = 1 ]; then
    local key missing=0
    for key in FLSEC_KEYFILE FLSEC_KEYALIAS FLSEC_KS_PASS FLSEC_KEY_PASS; do
      if [ -z "${!key}" ]; then
        echo "fatal: $key not provided, but required for signing" >&2
        missing=1
      fi
    done
    [ "$missing" -eq 0 ] || return 1
  fi
  [ -n "${FLSEC_KEYFILE:-}" ] || return 0
  if ! command -v realpath > /dev/null; then
    echo "fatal: realpath is required to check FLSEC_KEYFILE" >&2
    return 1
  fi

  local context path parent resolved resolved_parent
  if ! context="$(pwd -P 2>/dev/null)" || [[ "$context" = *$'\n'* || ! "$context" -ef . ]]; then
    echo "fatal: cannot check FLSEC_KEYFILE against the Docker build context" >&2
    return 1
  fi
  path="$FLSEC_KEYFILE"
  [[ "$path" = /* ]] || path="$context/$path"
  parent="${path%/*}"
  parent="${parent:-/}"
  if [[ "$path" = *$'\n'* || ! -f "$path" ]] ||
    ! resolved="$(realpath "$path" 2>/dev/null)" ||
    ! resolved_parent="$(realpath "$parent" 2>/dev/null)" ||
    [[ "$resolved" != /* || "$resolved" = *$'\n'* || ! "$resolved" -ef "$path" ||
      "$resolved_parent" != /* || "$resolved_parent" = *$'\n'* || ! "$resolved_parent" -ef "$parent" ]]; then
    echo "fatal: cannot resolve FLSEC_KEYFILE to a regular file" >&2
    return 1
  fi

  if named_path_in_build_context "$parent" "$context" ||
    in_build_context "$resolved_parent" "$context" ||
    in_build_context "${resolved%/*}" "$context"; then
    echo "fatal: FLSEC_KEYFILE must be outside the Docker build context" >&2
    return 1
  fi
  if [[ "${FLSEC_SIGNING_ENABLED:-}" = 1 && "$resolved" = *:* ]]; then
    echo "fatal: resolved FLSEC_KEYFILE contains a Docker mount separator" >&2
    return 1
  fi
  SIGNING_KEY_HOST_PATH="$resolved"
}

validate_signing_context || exit 1

read_property projectCompileSdk     PROJECT_COMPILE_SDK
read_property cmdlineTools          CMDLINE_TOOLS_VERSION
read_property cmdlineToolsChecksum  CMDLINE_TOOLS_CHECKSUM
read_property buildTools            BUILD_TOOLS_VERSION
read_property jdk                   JDK_VERSION

docker build -t "$IMAGE" -f "utils/repr_build/Dockerfile" . \
  --build-arg "PROJECT_COMPILE_SDK=$PROJECT_COMPILE_SDK" \
  --build-arg "CMDLINE_TOOLS_VERSION=$CMDLINE_TOOLS_VERSION" \
  --build-arg "CMDLINE_TOOLS_CHECKSUM=$CMDLINE_TOOLS_CHECKSUM" \
  --build-arg "BUILD_TOOLS_VERSION=$BUILD_TOOLS_VERSION" \
  --build-arg "JDK_VERSION=$JDK_VERSION" \
  --build-arg "USER_NAME=$USER_NAME" \
  || exit $?

docker volume inspect "$GRADLE_CACHE_VOLUME_NAME" > /dev/null 2>&1 ||
  docker volume create "$GRADLE_CACHE_VOLUME_NAME" || exit $?

docker_run() {
  local -a signing_args=()
  if [ "$FLSEC_SIGNING_ENABLED" = "1" ]; then
    local keyfile_in_container="/home/$USER_NAME/keystore.jks"
    signing_args=(
      -e FLSEC_SIGNING_ENABLED=1
      -e FLSEC_KEYFILE="$keyfile_in_container"
      -e FLSEC_KEYALIAS="$FLSEC_KEYALIAS"
      -e FLSEC_KS_PASS="$FLSEC_KS_PASS"
      -e FLSEC_KEY_PASS="$FLSEC_KEY_PASS"
      -v "$SIGNING_KEY_HOST_PATH:$keyfile_in_container:ro"
    )
  fi
  docker run "${signing_args[@]}" \
    -w "$REPO_MOUNT" \
    --user "$USER_NAME" \
    -v "$GRADLE_CACHE_VOLUME_BIND" \
    "$@"
}

docker_run_assemble() {
  local container tmp_out_dir cid_file container_id=""
  local track="$1" final_out_dir="${2:-out}"
  local status=0 container_cleanup=0 tmp_cleanup=0
  container="fl-build-$(uuidgen)" || {
    echo "fatal: uuidgen not available, aborting"
    return 1
  }
  mkdir -p "$final_out_dir" || return
  tmp_out_dir="$(mktemp -d "${TMPDIR:-/tmp}/fl-repr-build.XXXXXX")" || return
  cid_file="$tmp_out_dir/container-id"
  docker_run --name "$container" --cidfile "$cid_file" "$IMAGE" ./utils/repr_build/scripts/assemble.sh "$track" || status=$?
  [ ! -f "$cid_file" ] || container_id="$(<"$cid_file")"
  # A rejected Docker name must not clean up another run's container.
  if [[ "$container_id" =~ ^[a-f0-9]{64}$ ]]; then
    if [ "$status" -eq 0 ]; then
      docker cp "$container_id:$REPO_MOUNT/out" "$tmp_out_dir" &&
        cp -r "$tmp_out_dir/out"/* "$final_out_dir" || status=$?
    fi
    docker rm "$container_id" || container_cleanup=$?
  elif [ "$status" -eq 0 ]; then
    echo "fatal: Docker did not report a container ID, aborting"
    status=1
  fi
  # Both cleanups run, but neither may hide an assembly or copy failure.
  rm -r -- "$tmp_out_dir" || tmp_cleanup=$?
  [ "$status" -eq 0 ] || return "$status"
  [ "$container_cleanup" -eq 0 ] || return "$container_cleanup"
  return "$tmp_cleanup"
}

action="$1"
shift

case "$action" in
  "interactive"|"it")
    docker_run --rm -it "$IMAGE" /bin/bash
    ;;
  "assemble")
    docker_run_assemble "$@"
    ;;
  "clean")
    docker_run --rm "$IMAGE" ./gradlew clean --no-daemon
    ;;
  *)
    echo "Unknown action: $action"
    exit 1
    ;;
esac
