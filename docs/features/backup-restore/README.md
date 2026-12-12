# Backup and restore

The backup screen writes a validated ZIP to a document or shares it through a
temporary read grant. The restore screen copies a selected document into
private storage, validates it, and stages the selected components before
changing live data.

## Archive layout

Archives from version code 64 onward use these paths, independent of live storage names.

| Path | Component |
| --- | --- |
| `backup_metadata.json` | Required archive provenance |
| `backup_manifest.json` | Optional component manifest |
| `jetpref_datastore/florisboard-app-prefs.jetpref` | Preferences |
| `files/ime/keyboard/**` | Keyboard extensions |
| `files/ime/theme/**` | Theme extensions |
| `clipboard/clipboard_text_items.json` | Clipboard text |
| `clipboard/clipboard_images.json` | Clipboard images |
| `clipboard/clipboard_video.json` | Clipboard videos |
| `clipboard/clipboard_files/<numeric-id>` | Media shared by images and videos |

Clipboard support shipped in version code 95. Some development archives say 94,
so [archive validation](../../../app/src/main/kotlin/dev/patrickgold/florisboard/app/settings/advanced/BackupArchive.kt)
recognizes components by path. Missing components are unavailable for restore.
An explicit empty extension root is an available but empty component. Parent
directory entries are optional and extension subtrees stay opaque. Safe unknown
entries, including retired `files/ime/spelling/**`, count toward limits and are
ignored during restore.

New backups list keyboard, theme, clipboard, then preferences in the version 1
manifest and write explicit roots for selected extension types. An older archive
may omit the manifest. When present, it must decode, declare a supported
version, and match the known components found in the ZIP.
Well-formed unknown component IDs are ignored. A bad manifest rejects the
archive even if its paths would have passed legacy validation.

## Validation and staging

1. Take one counted private snapshot of the `content:` stream. Measure the
   actual bytes and ignore provider size metadata.
2. Bound the central directory, names, extra fields, and comments before opening
   a ZIP reader. The latest end record decides which central directory to read.
   A malformed trailing record rejects the archive.
3. The [ZIP session](../../../app/src/main/kotlin/dev/patrickgold/florisboard/app/settings/advanced/BackupArchiveSession.kt)
   binds the stager's plan to exact validated entries and declared sizes. Decode
   metadata and the manifest as strict UTF-8 with bounded reads and CRC checks.
4. Enable only available components and require a nonempty selection. Plans
   stage preferences, keyboard extensions, themes, then clipboard text, images,
   and videos. The screen separately chooses merge or replacement.
5. Recheck bytes, CRCs, and free space while staging selected entries. Create
   private files without following links and publish the completed tree by
   atomic move.

Reject unsafe or ambiguous paths, duplicate or conflicting entries, unsupported
entry types or compression, encryption, invalid metadata, and inconsistent sizes
or checksums. An archive with nothing restorable is invalid. Central directory
records are needed for checks that `ZipEntry` alone cannot perform. Backup and
extension gates share record decoding. Backups allow single-disk ZIP64 and
[extensions](../extensions/README.md) use stricter limits and reject ZIP64.

| Default budget | Limit |
| --- | ---: |
| ZIP file | 4 GiB |
| Entries | 10,000 |
| Central directory | 16 MiB |
| Expanded data | 8 GiB |
| One regular entry | 100 MB |
| Metadata / manifest | 16 KiB each |
| Preferences or one clipboard index | 32 MiB |
| Path / path segment | 1,024 / 255 UTF-8 bytes |
| ZIP extra / comment per entry | 4 KiB / 1 KiB |

Snapshot and staging each preserve a 128 MiB free-space reserve. Low free space
can reduce the effective budget. Absolute limits let highly compressible
preferences and clipboard text through.

## Commit and rollback

[RestoreTransaction](../../../app/src/main/kotlin/dev/patrickgold/florisboard/app/settings/advanced/RestoreTransaction.kt)
snapshots selected preferences and extension directories and validates
preferences in an isolated store. It applies those components and commits
clipboard history last in one Room transaction. Extensions retain load-time
semantic validation. On failure, it tries to restore touched snapshots in reverse
order, with up to two attempts per operation. Commit and rollback run without
cancellation once live data changes. Without a persistent journal, process
death or power loss can leave partial state. A failed rollback can require
manual recovery.

Clipboard media is staged only when a selected, valid record refers to it.
Unselected history stays intact and shared files are never blanket-deleted.
Exact install receipts remain until commit. A failed commit retries cleanup of
fresh installs and reports failures. Merge may reject a valid archive when
history or media budgets are full. There is no automatic eviction or
replacement-aware quota calculation.

Restore reduces legacy MIME lists only when the image or video family is clear.
Mixed families and unsafe wildcards fail. Clamp timestamps to the local
restore start. Display names are bounded and normalized. Missing names use `Image` or
`Video`, and conflicting names for the same media reference fail.

## Export, sharing, and cleanup

The writer follows the same limits and rejects source links and special files.
Copying and compression cooperate with cancellation. Entry order and timestamps
are stable so identical staged input produces identical ZIP bytes. The writer
publishes the private ZIP atomically. The normal restore session validates it
before Save or Share.

[BackupExportViewModel](../../../app/src/main/kotlin/dev/patrickgold/florisboard/app/settings/advanced/BackupExportViewModel.kt)
keeps the prepared document or pending share across rotation. The first picker
result owns the write and its non-cancellable cleanup. Once the chooser launches,
the route can close without retiring the share. The chooser receives
`application/zip` and an exact read grant to a non-exported, read-only provider.
The archive stays in private no-backup storage for one hour. New opens stop at
expiry and existing readers can finish. Startup and scheduled cleanup remove
expired shares. The cap is four active archives or 8 GiB. At the cap, the app
explains why sharing cannot start, keeps active shares, and still offers Save
to file.

The staged child and workspace each get two cleanup attempts. A child failure
cannot skip workspace cleanup, and cancellation propagates. A saved document
stays successful after an initial close failure. Background retry handles
remaining cleanup without keeping the backup button busy. The screen logs its
first close failure and the worker logs terminal failures. Both record only
failure types or classes. Keep archive paths, URIs, payload values, and exception
messages out of diagnostics.

## Verification

Run the [app JVM suite and local merge gate](../../testing.md).

Run the focused Android checks for storage, clipboard, export, and cleanup.

```shell
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=\
dev.patrickgold.florisboard.app.settings.advanced.BackupArchiveStagerAndroidTest,\
dev.patrickgold.florisboard.app.settings.advanced.BackupFilesSelectorAndroidTest,\
dev.patrickgold.florisboard.app.settings.advanced.ClipboardBackupPayloadAndroidTest,\
dev.patrickgold.florisboard.app.settings.advanced.ClipboardRestoreCommitAndroidTest,\
dev.patrickgold.florisboard.app.settings.advanced.ClipboardManagerBackupAndroidTest,\
dev.patrickgold.florisboard.app.settings.advanced.BackupExportViewModelAndroidTest,\
dev.patrickgold.florisboard.app.settings.advanced.BackupShareIntentAndroidTest,\
dev.patrickgold.florisboard.app.settings.advanced.BackupShareLeaseExpiryAndroidTest,\
dev.patrickgold.florisboard.app.settings.advanced.BackupShareLeaseProviderAuthorizationAndroidTest,\
dev.patrickgold.florisboard.lib.cache.CacheManagerAndroidTest
```
