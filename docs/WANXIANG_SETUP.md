# Wanxiang setup after installation

**如果装的是 Debug Preview 2：** 不要继续下面的联网安装步骤。请直接使用[该预览版已校验的手动安装步骤](PREVIEW_2_WANXIANG_SETUP.md)。

## 简体中文快速设置

**当前下载状态（2026-12-05）：** 上游已移除 v0.3.4 Debug Preview 2 固定的语法模型（资产 `763629573`），首次联网安装会失败。当前 LTS 发布页的同名 `.gram` 是不同文件，无法通过这个 APK 的校验。已就绪的本机资源可以继续离线使用，请勿为了重试而删除；只有先前保存且与下表大小、SHA-256 完全一致的原版文件才可用于手动安装。正式版 v0.3.2 不受这次资源变更影响。

1. 打开 MIANCAK，在启动页顶部或应用内设置找到**万象中文输入**。
2. 点**下载安装（…）**。应用会下载并校验万象 Base 和离线语法模型（合计约 417 MB），再准备中文输入。已有匹配资源时，无需重复下载。
3. 看到「中文输入资源已就绪」后，用键盘的语言键切换到中文。此后无需联网即可输入。

建议使用稳定的 Wi‑Fi，并留在**万象中文输入**页面直到资源就绪。如果资源已下载并校验、等待安装，只需返回该页继续。

如果已有旧版精确匹配的语法模型，可以选择**从已校验的文件安装**。先选[万象 Base v18.1.13 ZIP](https://github.com/amzxyz/rime-wanxiang/releases/download/v18.1.13/rime-wanxiang-base.zip)，再选 `wanxiang-lts-zh-hans.gram`（不是 `.dlm`）。不要选择每日构建（nightly）的同名 ZIP；文件名相同也不代表版本匹配。两份文件必须符合下表所列的大小和 SHA-256。

The 0.3.4 candidate keeps MIANCAK's engine, all pinned Wanxiang Lua and runtime configuration, the small compatibility vocabulary, and the original licenses in the APK. Setup downloads the remaining Wanxiang Base data and the Simplified Chinese grammar. The frozen v0.3.3 APK contains the earlier grammar and the full Base.

## Set up Chinese input

**Download status (2026-12-05):** The pinned upstream grammar asset is no longer available. Debug Preview 2 cannot complete first-time online setup; the LTS file now listed under the same name does not pass this APK’s verification. Existing verified installations remain usable offline. The manual steps require a previously saved copy that matches the exact pin below.

Open **Wanxiang Chinese input** at the top of the launcher or in MIANCAK Settings. If the exact pack is already installed, the screen reports ready and skips transfer. Otherwise tap **Download and install** once. MIANCAK downloads both files (416,983,665 bytes), verifies them and prepares offline Chinese input. English and literal input work on a fresh install before setup. If the earlier verified pack is present, Chinese input can continue offline while the new download is unavailable, in progress or cancelled. After the resource check and first compilation complete, use the keyboard language key to switch to Chinese. Ordinary typing and later restarts use local files.

You can cancel the transfer or leave the screen and return to complete setup. The screen shows separate transfer, unpacking and compilation states. A retry starts a new transfer. An interrupted install never exposes incomplete resources to the engine. Opening **Wanxiang Chinese input** can reclaim an abandoned partial model even while offline. The background check only removes a lone incomplete model from known staging when it can acquire the setup lock immediately. Keep sufficient free storage for the verified resources, the temporary Base ZIP and the compilation reserve. Initial Android setup and model load timings still need measurement.

If the exact transfer is unavailable, **Install from verified files** uses the standard Android file picker. Select the original Base ZIP and then the matching `.gram`. Both files still have to pass the same size, SHA-256 and archive checks. MIANCAK verifies a real candidate through the offline engine using a disposable user directory before activation. Existing imported YAML, selection history, keyboard layouts and learning remain in their original locations. A damaged pack at the same identity is preserved when repaired. Data from older vocabulary can remain active through the existing recovery route.

| Resource | Pinned source | Bytes | SHA-256 |
| --- | --- | ---: | --- |
| Wanxiang Base v18.1.13 | [`amzxyz/rime-wanxiang` asset 746092731](https://api.github.com/repos/amzxyz/rime-wanxiang/releases/assets/746092731) | 26,197,573 | `2a94c48aa51eab2de20b4fdc89e065c05c828875b2bb3336a680f7c140ef088d` |
| `wanxiang-lts-zh-hans.gram` | [`amzxyz/rime-wanxiang-data` asset 763629573](https://api.github.com/repos/amzxyz/rime-wanxiang-data/releases/assets/763629573) | 390,786,092 | `e9ddd501b7d536bc5ea1346f8f900ae49a719a05be349e0a17cb27e717143ca5` |

Setup makes anonymous HTTPS GET requests to the two numeric asset endpoints. GitHub can stream the binary or redirect to its release CDN. Responses must pass the pinned lengths and SHA-256 checks. Typing, custom configuration and learning stay on the device. The upstream Base ZIP includes additional files. Setup extracts only the locked dictionary and data entries; runtime code and schema overlays come from the signed APK. On 2026-11-20 both candidate asset URLs served binaries and the earlier grammar asset `747939897` returned HTTP 404. An existing verified earlier bundle remains eligible for offline reuse. [GitHub release asset API](https://docs.github.com/en/rest/releases/assets#get-a-release-asset)

The upstream Base and Wanxiang Data releases remain the distribution origin. Base carries its upstream CC BY 4.0 license. Wanxiang Data describes the model as generated data and applies CC BY 4.0 to its original data. Its scope and notices retain separate terms for third-party inputs and updater code. The APK retains the original notices, release identifiers and attribution. This candidate uses no project mirror. [Base license](https://github.com/amzxyz/rime-wanxiang/blob/9704d41ee6e52bac3f66618a267826d360aa64ee/LICENSE), [Model release](https://github.com/amzxyz/rime-wanxiang-data/releases/tag/LTS), [Data license scope](https://github.com/amzxyz/rime-wanxiang-data/blob/e6033a6042390e798e2a2cbf9a6c8ea707f7d8c7/LICENSE-SCOPE.md), [Data notices](https://github.com/amzxyz/rime-wanxiang-data/blob/e6033a6042390e798e2a2cbf9a6c8ea707f7d8c7/NOTICE.md)

## Verification

`python3 scripts/prepare_rime.py` generates the APK asset directory without fetching the model. `--with-runtime-fixture` verifies and stages the exact model for host tests and caches it under `.native/wanxiang-downloads/model-763629573/`. The earlier cache file remains available for its own lock. `scripts/check_native_apk.py` checks the packaged overlays and the download plan. For guarded offline Android testing, set `MIANCAK_WANXIANG_FIXTURE_DIR` to a directory containing matching `base-v18.1.13.zip` and `wanxiang-lts-zh-hans.gram` files. The driver checks both pins before copying them to the disposable guest. The fixtures and any guest logs, screenshots or user data stay outside published evidence.

On Android 15+, use separate targets for the two fresh entry orders and the overwrite. The exact-manifest case should skip transfer. On the current changed-manifest fixture, verify the earlier pack works offline while the update is unavailable or interrupted. Check actual Chinese input, original YAML and learning before activating the new pack, then verify reuse after reboot. Keep live HTTPS transfer, cancellation, corrupt file and storage exhaustion as distinct cases. The formal signed upgrade still needs its own verified inputs and Android evidence. See the [private runbook](ANDROID_ACCEPTANCE_RUNBOOK.md) and [Wanxiang acceptance](WANXIANG_ACCEPTANCE.md).
