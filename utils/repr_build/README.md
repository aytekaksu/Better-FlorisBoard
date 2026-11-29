# Reproducible builds

From the repository root, run `bash utils/repr_build/run.sh assemble TRACK` with
Bash 4+, Docker, and `uuidgen`. Use `stable` for release, `preview` for beta, or
`debug` for an APK without an app bundle. The default output directory is `out`.

For stable or preview signing, supply `FLSEC_SIGNING_ENABLED=1`,
`FLSEC_KEYFILE`, `FLSEC_KEYALIAS`, `FLSEC_KS_PASS`, and `FLSEC_KEY_PASS`.
Keep the keystore outside the repository and the Docker build context. The
wrapper checks any configured key path before invoking Docker, even with
signing disabled. Relative paths start from the build context. A configured
name inside the context, including a symlink there, or a target that resolves
inside it is rejected. An allowed key is mounted read-only at its resolved
path. This check requires host `realpath` and does not accept newline paths.
For signing, the resolved key path cannot contain a colon (Docker uses it
to split the mount arguments).

The wrapper does not scan for other files, copies, or hard-link aliases of a
key. Keep those outside the build context too, and do not move or replace files
while preparing a build.

Run `bash utils/repr_build/tests/signing-context.sh` to check the boundary with
dummy files and fake Docker.
