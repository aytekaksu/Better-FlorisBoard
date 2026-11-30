#!/usr/bin/env bash
set -euo pipefail

[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted &&
    ${GITHUB_REPOSITORY:-} == aytekaksu/Better-FlorisBoard && ${GITHUB_EVENT_NAME:-} == push &&
    ${GITHUB_REF:-} == refs/heads/codex/proof-compiler-defaults-1130 && $(uname -s) == Linux ]]

assert_source() {
    local checkout=$1 sha=$2 tree=$3
    [[ $(git -C "$checkout" rev-parse HEAD) == "$sha" &&
        $(git -C "$checkout" rev-parse 'HEAD^{tree}') == "$tree" &&
        -z $(git -C "$checkout" status --porcelain=v1 --untracked-files=all) ]]
}

cd "$GITHUB_WORKSPACE"
scratch=$(mktemp -d "$RUNNER_TEMP/compiler-proof.XXXXXX")
probe=$GITHUB_WORKSPACE/proof/.github/scripts/compiler-inventory.gradle
args=(--no-daemon --no-configuration-cache --no-configure-on-demand --no-parallel
      --console=plain --max-workers=2)
tasks=(
    :app:assembleDebug :autocorrect-provider-fixture:assembleDebug :benchmark:assembleBenchmark
    :lib:android:assembleDebug :lib:autocorrect-api:assembleDebug :lib:color:assembleDebug
    :lib:compose:assembleDebug :lib:snygg:assembleDebug
    :lib:kotlin:compileKotlin :lib:kotlin:compileTestKotlin
    :lib:autocorrect-host-core:compileKotlin :lib:autocorrect-host-core:compileTestKotlin
)

assert_source base "$BFB_BASE" "$BFB_BASE_TREE"
assert_source target "$BFB_TARGET" "$BFB_TARGET_TREE"
[[ $(git -C proof rev-parse HEAD) == "$GITHUB_SHA" &&
    $(git -C proof rev-parse 'HEAD^') == "$BFB_TARGET" &&
    $(git -C target rev-parse 'HEAD^') == "$BFB_BASE" ]]
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" 'platforms;android-36' 'build-tools;36.0.0' >/dev/null

gradle_phase() {
    local checkout=$1 log=$2
    shift 2
    if ! (cd "$checkout" && ./gradlew "${args[@]}" "$@") >"$log" 2>&1; then
        echo "COMPILER_PROOF_FAILED $checkout ${log##*/}"
        awk '/^\* What went wrong:/ {n=16} n>0 {print; --n} /^\* Try:/ {n=0}' "$log" | head -60
        return 1
    fi
}

for checkout in base target; do
    gradle_phase "$checkout" "$scratch/$checkout.model.log" -I "$probe" help
    grep '^BFB_COMPILER_MODEL' "$scratch/$checkout.model.log" > "$scratch/$checkout.model"
    count=$(wc -l <"$scratch/$checkout.model")
    [[ "$count" -ge 50 ]]
done
diff -u "$scratch/base.model" "$scratch/target.model"
model_sha=$(sha256sum "$scratch/target.model" | cut -d' ' -f1)
echo "COMPILER_MODEL_MATCH $model_sha $count"

gradle_phase target "$scratch/target.build.log" "${tasks[@]}"
assert_source base "$BFB_BASE" "$BFB_BASE_TREE"
assert_source target "$BFB_TARGET" "$BFB_TARGET_TREE"
jq -cn --arg proof "$GITHUB_SHA" --arg base "$BFB_BASE" --arg base_tree "$BFB_BASE_TREE" \
    --arg target "$BFB_TARGET" --arg target_tree "$BFB_TARGET_TREE" --arg model "$model_sha" \
    --argjson rows "$((count))" --argjson tasks "${#tasks[@]}" \
    '{proof:$proof,base:$base,base_tree:$base_tree,target:$target,target_tree:$target_tree,model_sha256:$model,rows:$rows,build_tasks:$tasks,passed:true}' |
    sed 's/^/BFB_COMPILER_PARITY_RECEIPT /'
