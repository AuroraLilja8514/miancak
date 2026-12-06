# Debug Preview 2：手动安装万象

本说明仅适用于 [v0.3.4-debug-preview.2](https://github.com/AuroraLilja8514/miancak/releases/tag/v0.3.4-debug-preview.2) 的 **MIANCAK (Debug)**。上游已移除此 APK 固定的语法模型（资产 `763629573`），因此首次**下载并安装**会失败。若万象已就绪，可以继续离线使用，不要为重试而删除资源或清除应用数据。正式版 v0.3.2 不受影响。

1. 下载[万象 Base v18.1.13 ZIP](https://github.com/amzxyz/rime-wanxiang/releases/download/v18.1.13/rime-wanxiang-base.zip)，保持 ZIP 完整，不用解压。
2. 直接下载[已核对的简体语法模型 `.gram`](https://github.com/OrdChaos/RIME-LMDG.snapshot/releases/download/20261118220543/wanxiang-lts-zh-hans.gram)，不用解压。若直链失效，再使用 [FuyaoRime 2026-12-03 归档](https://github.com/skyrocketingHong/FuyaoRime/releases/download/v20261203/fuyaorime-20261203.zip)，仅解压根目录的 `wanxiang-lts-zh-hans.gram`。不要选当前 LTS 的同名文件或 `.dlm`。
3. 在应用的启动页顶部打开 **万象中文输入 → 从已校验的文件安装**。先选择原样保留的 Base ZIP，再选择解压出的 `.gram`。等资源显示就绪后，再用键盘的语言键切到中文。

开始前建议预留约 1.2 GB 可用空间。若在手机上保留备用 ZIP 并解压，建议预留约 1.6 GB；也可在电脑上解压后只复制所需的两个文件。

| 选择的文件 | 字节数 | SHA-256 |
| --- | ---: | --- |
| `rime-wanxiang-base.zip` | 26,197,573 | `2a94c48aa51eab2de20b4fdc89e065c05c828875b2bb3336a680f7c140ef088d` |
| `wanxiang-lts-zh-hans.gram` | 390,786,092 | `e9ddd501b7d536bc5ea1346f8f900ae49a719a05be349e0a17cb27e717143ca5` |

两份文件已在电脑上与已发布 APK 的校验值核对，并通过电脑端安装流程检查；Android 15 实机流程仍待验证。这不是正式版发布。
