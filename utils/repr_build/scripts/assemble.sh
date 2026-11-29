#!/bin/bash

TRACK="$1"
OUTPUT_DIR="out"
OUTPUT_VERSION_DIR=""
OUTPUT_VERSION_NAME=""

case "$TRACK" in
  stable) variant=release; task_suffix=Release ;;
  preview) variant=beta; task_suffix=Beta ;;
  debug) variant=debug; task_suffix=Debug ;;
  *)
    echo "fatal: specified unknown track '$TRACK', aborting"
    exit 1
    ;;
esac

find_executable() {
  local executable_path
  local executable_name="$1"
  local target_var_name="$2"
  executable_path="$(find / -name "$executable_name" 2>/dev/null | head -n 1)"
  [ -n "$executable_path" ] || {
    echo "fatal: $executable_name not found, aborting..."
    return 1
  }
  executable_path="$(realpath "$executable_path")"
  echo "using $executable_name at: $executable_path"
  declare -g "$target_var_name"="$executable_path"
}

init_signing() {
  if [ "$FLSEC_SIGNING_ENABLED" = "1" ]; then
    echo "signing requested, initialize..."
    [ "$TRACK" != debug ] || {
      echo "fatal: requested signing for track 'debug', aborting..."
      return 1
    }
    find_executable apksigner APKSIGNER_PATH || return 1
    find_executable jarsigner JARSIGNER_PATH || return 1
  else
    echo "signing not requested, skipping..."
  fi
}

sign_and_write_apk() {
  local APK_PATH="$1"
  echo -n "signing APK ... "
  "$APKSIGNER_PATH" sign -v \
    --ks "${FLSEC_KEYFILE}" \
    --ks-key-alias "$FLSEC_KEYALIAS" \
    --ks-pass "pass:$FLSEC_KS_PASS" \
    --key-pass "pass:$FLSEC_KEY_PASS" \
    --out "$APK_PATH" \
    "$APK_PATH"
}

sign_and_write_aab() {
  local AAB_PATH="$1"
  echo -n "signing AAB ... "
  "$JARSIGNER_PATH" -sigalg SHA256withRSA -digestalg SHA256 \
    -keystore "${FLSEC_KEYFILE}" \
    -storepass "$FLSEC_KS_PASS" \
    -keypass "$FLSEC_KEY_PASS" \
    -signedjar "$AAB_PATH" \
    "$AAB_PATH" "$FLSEC_KEYALIAS"
}

calculate_and_write_sha256sum() (
  local file_name="${1##*/}"
  local checksum="$file_name.sha256"
  echo -n "calculate sha256sum ... "
  cd "${1%/*}" || { echo "failed (cd dir)"; return 1; }
  sha256sum "$file_name" > "$checksum" || { echo "failed (sha256 generate)"; return 1; }
  sha256sum -c "$checksum" || { echo "failed (sha256 verify)"; return 1; }
)

build() {
  local type="$1" task="$2" build_dir="app/build/outputs/$3/$variant"
  local log_path="$OUTPUT_DIR/tmp_$type.log"
  local file_name file_path output_file
  echo -n "build: $task ... "
  if ./gradlew "$task" --profile > "$log_path" 2>&1; then
    echo "done"
  else
    echo "failed, aborting..."
    return 1
  fi
  if [ "$type" = apk ]; then
    local metadata="$build_dir/output-metadata.json"
    file_name="$(jq -r '.elements[].outputFile' "$metadata")" || return 1
    OUTPUT_VERSION_NAME="$(jq -r '.elements[].versionName' "$metadata")" || return 1
    [ -n "$OUTPUT_VERSION_NAME" ] || {
      echo "fatal: build version is empty, aborting..."
      return 1
    }
    [ "$TRACK" = debug ] || OUTPUT_VERSION_NAME="$OUTPUT_VERSION_NAME-$TRACK"
    OUTPUT_VERSION_DIR="$OUTPUT_DIR/$OUTPUT_VERSION_NAME"
    mkdir -p "$OUTPUT_VERSION_DIR" || return 1
  else
    file_name="app-$variant.aab"
  fi
  file_path="$build_dir/$file_name"
  output_file="$OUTPUT_VERSION_DIR/florisboard-$OUTPUT_VERSION_NAME.$type"
  echo "generated $type: $file_path"
  if [ ! -f "$file_path" ]; then
    echo "fatal: $type not generated, aborting..."
    return 1
  fi
  cp "$file_path" "$output_file" || return 1
  mv "$log_path" "$output_file.log" || return 1
  if [ "$FLSEC_SIGNING_ENABLED" = "1" ]; then
    if [ "$type" = apk ]; then
      sign_and_write_apk "$output_file" || return 1
    else
      sign_and_write_aab "$output_file" || return 1
    fi
  fi
  calculate_and_write_sha256sum "$output_file"
}

mkdir "$OUTPUT_DIR" || exit 1
init_signing || exit 1
build apk "assemble$task_suffix" apk || exit 1
if [ "$TRACK" != debug ]; then
  build aab "bundle$task_suffix" bundle || exit 1
fi

cp -r "build/reports" "$OUTPUT_VERSION_DIR/" || exit 1
