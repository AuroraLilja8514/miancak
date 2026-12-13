# Wanxiang Android acceptance plan

The next release candidate is [0.3.4 with post-install resources](releases/0.3.4.md). The bundled 0.3.3 procedures and any dated results below apply to their original source.

Application minimum: Android 13 / API 33. Actual runtime scope: Android 15+ /
API 35+, using an authorized named disposable empty guest or a separately
authorized test device. No API 23 or API 33 emulation is requested. Host engine
tests, static APK inspection and instrumentation compilation do not satisfy this
plan. All cases below remain pending actual Android execution for the combined
release candidate.

Record the exact source tree/application fingerprint, APK digest/size, actual
API, ABI, image/device and page size for each run. Keep original failures and
finite watchdogs. Use the maintained guest guards and wrapper; public evidence
remains exactly the typed `summary.json` / `heartbeat.jsonl` boundary. Raw logs,
screenshots, hierarchies, preferences and learning data remain local/ephemeral.

Use the [short private runbook](ANDROID_ACCEPTANCE_RUNBOOK.md) for the exact-build
clean and overwrite sequences on the available Android target.

## Post-install resource flow

[Chinese input setup](WANXIANG_SETUP.md) explains the resource split. Both offline first-install paths start with an unused guest and normally enable and select the IME. They require offline direct text, the unavailable Download response, rejection of a corrupt model, and normal DocumentsUI installation from the exact pair in `MIANCAK_WANXIANG_FIXTURE_DIR`. They then check Chinese, Shift, reopen and reboot. The independent Settings-first HTTPS job requires the same offline and corrupt checks, then the actual Download action. Its host stages only the Base and corrupt file. Public Download must fetch the dated archive and verify both the archive and the exact grammar inside it. The device goes offline again before Chinese input, reopen and reboot. Record elapsed transfer, unpacking and native compilation separately on Android 15+. Actual runs, interruption and retry remain pending.

### Bundled-to-split overwrite fixture

This same-manifest fixture uses the earlier grammar on both APKs. Keep it on
the matching source checkpoint. The current replacement candidate with asset `830966526` changes
the resource manifest. On that candidate, test an earlier installed pack before
refresh, with the new endpoint unavailable, after interruption and after
successful activation. Verify actual earlier Chinese input until activation,
and verify the same preferences, user originals and learning after reboot.

Run the [private upgrade driver](../scripts/bundled_delivery_upgrade_tests.sh)
on its own unused, named `miancak-words` API 35 guest. The baseline is the
verified bundled debug APK at version code 6. Build the split debug APK and its
instrumentation with `./gradlew -PmiancakVersionCode=7 :assembleDebug :assembleDebugAndroidTest`.
Use matching debug signing and record the three expected APK SHA-256 values as
`MIANCAK_BUNDLED_APK_SHA256`, `MIANCAK_SPLIT_APK_SHA256` and
`MIANCAK_TEST_APK_SHA256`. With the standard pinned SDK/JDK environment,
`--preflight` followed by the three APK paths verifies identities, signer,
deployment roles and the exact shared manifest without ADB. The value 7 is a
fixture build override. The production version and formal upgrade gates are
separate.

```sh
MIANCAK_TEST_DISPOSABLE_GUEST=true MIANCAK_TEST_API=35 \
  python3 scripts/public_test_evidence.py run --scenario word-table -- \
    bash scripts/bundled_delivery_upgrade_tests.sh bundled-v6.apk split-v7.apk split-androidTest.apk
```

The first phase creates synthetic preferences, imports a dictionary and a
`.custom.yaml` patch, applies both and creates real native learning. The driver
installs the split APK over the baseline while offline. It supplies no setup
files and requires a changed boot ID before the final phase. The test checks
that the compatible model and selected deployment are reused, the original
YAML bytes and preferences survive, the patch and table still affect native
input, and the original learning database retains its synthetic entry without
changes from the no-learning check. Run this separately from clean onboarding
and the older formal-signer upgrade. It exercises the native input path. The
receiver-editor and ordinary UI checks remain in the first-install and
interaction drivers. Fixture logs and its app-sandbox snapshot are private.

## First deployment, waiting and resource cost

The upstream [Android deployment guide](https://github.com/amzxyz/rime-wanxiang/blob/wanxiang/docs/doc/fcitx5-android.md)
explains that dictionary compilation, grammar loading and Lua configuration can
make first deployment slow. That guide describes Fcitx5-Android, not measured
MIANCAK timings. It does not authorize extending MIANCAK's existing deadlines.

| Case | Required observations |
| --- | --- |
| Fresh installation, IME-first and application/settings-first | Keep the original ordinary enablement routes and no preference seeding. Measure monotonic time from the first Chinese-editor request to first usable candidates, then to actual committed synthetic text. Account separately for packaged-data verification/copy and engine deployment where observable. |
| Waiting feedback | The candidate view has an initialization state and word-table settings has a busy state. Verify that each is visibly shown and accessible while its own work is pending, UI remains responsive, queued/stale input is handled correctly, and ready is not displayed before real candidates. Check English/Chinese, rotation and recreation. Existing strings/code alone are not visual acceptance. |
| Cold versus warm | Keep first install/deployment, process reopen and warm resume distinct. `WordPackQualityTest` starts its engine timing after the shared-data copy; this does not measure the entire first-install user wait. Record both scopes without combining them. |
| Existing quality/resource gates | Retain the 70-case accuracy and baseline comparisons, 512 MiB process-PSS, 180-second cold engine deployment and 200 ms core-JNI P95 gates. Record failure rather than relaxing a limit because upstream warns of slow deployment. Measure model/storage/copy-fallback costs; a real model load on Linux is not a phone benchmark. |

## Interruption and recovery

Use separate fresh scenarios, bounded by the unchanged driver deadlines. An
interruption is a distinct case, not a retry to erase a failed run.

| Interruption point | Required result |
| --- | --- |
| Initial asset verification/copy or native compilation | Terminate only the owned test app at a recorded pending stage; reopen through the ordinary route. Partial data must not be presented as ready. Verify intact bundled data is repaired/validated and synthetic Chinese text is committed, or preserve the actual failure. |
| Preparation failure with retained data | Verify active/previous/custom-patched or earlier packaged data is checked and reachable, the retained-data notice survives a page change, and reopen does not repeat a saved failed preparation. Explicit retry must preserve saved choices/originals on failure and clear recovery only after real compilation/probe/pointer commit. Include a failure to persist recovery metadata without treating a host fixture as actual Android full-storage acceptance. |
| Custom dictionary/config deployment before pointer commit | Keep the previous working selection and exact imported originals. Reopen without activating a partial staged version; verify the previous candidates, patches and private policy. |
| After selection commit, before UI reports completion | Reopen the committed deployment and verify actual text, no duplicate source import, retained recovery choice and accurate status. A UI error is not proof the pointer was rolled back. |
| Learning recovery snapshot/export | Retain the original old DB byte-for-byte; a verified pristine snapshot remains after later failure. Preview cannot activate incomplete or unsupported output. Explicit discard removes only managed copies. |
| Learning recovery confirmation | Exercise changed old learning, changed selection, damaged output, failed compilation and an interrupted catalog/selection/status step. Retain originals, snapshot and any imported recovered source; verify authoritative selection, no automatic DB conversion, and clearly bounded ranking/deletion limitations. |
| Reopen/reboot/overwrite | Keep existing named-guest boot-ID/reboot checks and pinned historical upgrade baseline. Verify current preferences/layouts/catalog/patches and old/new learning remain separate through actual Android 15 overwrite and reboot. No uninstall/clear-data remedy or mocked host result substitutes for this check. |

Implementation and host-versus-device boundaries are in
[DEPLOYMENT_RECOVERY.md](DEPLOYMENT_RECOVERY.md). The isolated native/feedback
instrumentation cases must execute on the exact candidate; their presence or
successful compilation is not a recovery result.

## Input and configuration acceptance

Run the existing native, interaction, normal first-install, word-table/quality,
upgrade and reboot drivers with their original assertions. Cover normal and
protected editors after remembering a normal schema; private input must leave
learning/statistics unchanged. Exercise actual Files imports, apply/disable,
recovery, the four approved spelling selectors and their dependent schemas, and
the optional recovered-phrases confirmation. Candidate actions must reach the
receiving editor; source configuration and keycap text are insufficient.

### Confirm that the active grammar loaded

The Android build links `librime-octagram` at
`57d18b9f58e5284bd891d559f6bdd16cf60341e9` into `libmiancak_rime.so`.
`GramDb::Load()` emits `loading gram db:` before opening the file. The
`found double array image of size` message follows the metadata checks and
precedes installation of the trie array. `GetDb()` only retains the object
after `Load()` succeeds. The build forces `ENABLE_LOGGING=OFF`, so neither
message is available in Logcat for the delivered APK. The Java `MIANCAK-Rime`
ready message can also follow a retained-data recovery. See the
[source lock](../native/sources.lock.json), [CMake flags](../native/CMakeLists.txt)
and [pinned loader](https://github.com/lotem/librime-octagram/blob/57d18b9f58e5284bd891d559f6bdd16cf60341e9/src/gram_db.cc#L13-L48).

After successful setup, the current split candidate installs model asset `830966526`
under credential-protected `files/rime/shared-<manifest-sha256>/wanxiang-lts-zh-hans.gram`.
Derive the directory from the tested APK's Rime manifest. Verify the digest from
that APK's `assets/rime/delivery.json`. Debug Preview 2 used the separate, now-retired asset `763629573`. The frozen bundled
APK instead copies earlier asset `747939897` from its packaged `assets/rime/`
under `shared-0145043eedcb191eab8eaa70cee72e5850ca047eb333beff19568736880e10e3`.
The active selection can use a different validated shared directory. Use a fresh
test user for the exact-pack probe to rule out a same-named user model.
[Asset installer and path selection](../srcs/juloo.keyboard2/input/RimeData.java)

On an authorized API 35 `miancak-interactions` guest, run the existing `native`
stage of `scripts/emulator_tests.sh` with the verified app and test APKs after
explicit resource setup.
`RimeNativeTest.englishHandoffKeepsRawInputAndExplicitPartialSelectionWithoutGuessing`
case verifies the packaged bundle with `RimeData.bundled()` and opens it directly
using an empty test user directory. The bundled `miancak-profile.json` requires
JNI startup to load the Octagram and Lua modules and get the named database
successfully. That startup throws if the model fails to open. Record the case's
result as the loader observation for its session. Keep the prepared native run
apart from both clean-install scenarios. See [the device case](../androidTest/juloo/keyboard2/input/RimeNativeTest.java),
[JNI startup](../native/rime_jni.cc) and [the readiness guard](../native/wanxiang_runtime.h).

The earlier bundled build's Linux comparison used fresh user and build
directories and kept the same Base schema, dictionary and manifest in both roots. The real JNI opened the
bundled model and kept it mapped. The root missing only the `.gram` file was
refused at the JNI guard. A separate host probe called the same pinned librime
C API beneath that guard to compare ranking, with fresh sessions and no candidate
commits. The compiled schemas, Wanxiang table and prism matched by hash. For
`yiyuanmenkoukeyidache`, the top candidate was `医院门口可以打车` with the model and
`医院门口渴一大车` without it. The other eight synthetic inputs kept their order.
Use this phrase as a ranking spot check on default full Pinyin. The result can
vary with schema, context and learning. The no-model comparison is a host
negative control and the Android loader and ranking checks are pending.

### Onboarding and Shift on API 35

Run [the existing first-install driver](../scripts/first_install_tests.sh)
twice with the same verified application and test APKs. Each entry order needs
its own previously unused, named disposable guest and fresh evidence directory.
The driver checks the actual guest API and unused installation, disables Wi-Fi
and mobile data before use and again after reboot, and runs clean-install,
process reopen and guest reboot as separate phases. Each phase checks for an
offline network state. Use the existing finite budgets and changed boot-ID check.

| Entry order | Actual actions and receiver assertions |
| --- | --- |
| `settings-first` | Open the shipped launcher and its Settings UI before enabling or typing. Check the default MIANCAK QWERTY selection, then enable through Android's switch and choose MIANCAK through its picker. Check the visible `zh` page and exact `你好。` in the shipped try-here editor. Revisit Settings and verify the same default and `，` output. The driver applies Android's `zh-CN` app locale and leaves app preferences to the ordinary UI. |
| `ime-first` | Start in Android's keyboard settings on a different clean guest. Enable and select through the system UI, type on the initial default page, and visit the app's Settings after input. Apply the same layout, punctuation, reopen and reboot assertions. |

Both paths read the whole text from the focused try-here editor when the
language control releases unselected `nihao` as literal letters. In every
lifecycle phase, type `nihaoshijie` on the visible keyboard, tap `你好`, check
that the prefix is still composing and the editor has received no additional
text, then tap center Shift. The exact new suffix must be `你好shijie`. Confirm
that composition clears, the next `q` appends `Q`, and returning to Chinese
appends `你好。`. Check the exact editor text again after rotation. The existing
native and prepared interaction suites also cover the engine boundary, the
unselected Shift case and idle Shift latch/lock. Prepared fixtures seed
configuration, so keep them separate from either unused install.

On an authorized test host, use the same wrapper and scenario as CI. Provide the
verified pair at `artifacts/app-debug.apk` and
`artifacts/app-debug-androidTest.apk` in the run's isolated workspace.

```sh
MIANCAK_TEST_DISPOSABLE_GUEST=true MIANCAK_TEST_API=35 MIANCAK_ENTRY_ORDER=settings-first \
  python3 scripts/public_test_evidence.py run --scenario first-install -- bash scripts/first_install_tests.sh
```

Use `MIANCAK_ENTRY_ORDER=ime-first` for the independent clean guest. Follow the
existing staging step in [CI](../.github/workflows/ci.yml) with the actual driver
outcome, test harness revision, API and entry order. Preserve the app APK digest
and test APK digest in the private run record.

For a failed setup or test, inspect the actual foreground before dismantling the
guarded guest. The first-install driver captures `foreground-on-failure.png`
locally on a failing exit while ADB is available. Read it with the window dump
and, if produced, the instrumentation's phase-specific final image and hierarchy
from before its teardown. Record the failed phase, whether MIANCAK was actually
enabled/selected and which window is visible. A lost transport or unavailable
capture leaves the foreground unknown. The existing one-time Pixel Launcher ANR
recovery applies only when that exact dialog is observed. Keep the earlier
reboot-phase failure separate from the earlier clean-install enablement failure;
their causes remain unresolved. Raw screen and diagnostic files stay ephemeral
and local. Only the existing typed summary and heartbeat are eligible for staging.

Retain the earlier anticircle duplicate-output and settings-first reboot
failures until an exact-source Android regression run resolves them. Independently
prepared N3 work must be authorized, integrated and tested at the final head;
this branch's host results do not certify it. Physical ARM, verified 16 KiB guest
runtime and genuine formally signed two-version upgrades remain separate from
software-x86 runs and static ELF/ZIP alignment.
