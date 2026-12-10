# Debug Preview 3：万象安装与手动备用方式

本说明仅适用于 [v0.3.4-debug-preview.3](https://github.com/AuroraLilja8514/miancak/releases/tag/v0.3.4-debug-preview.3) 的 **MIANCAK (Debug)**。它是预览版，不是正式版；Android 15 验收尚未完成。

## 优先使用一键安装

在启动页打开 **开启万象输入**，或在 MIANCAK 应用设置中打开 **万象中文输入**，选择下载安装。已显示资源就绪时，无需重新安装。请在 Android 的 **选择键盘** 中选中要测试的键盘，然后用键盘上的语言键切换到中文。

## 一键安装失败时

1. 下载[万象 Base v18.1.13 ZIP](https://github.com/amzxyz/rime-wanxiang/releases/download/v18.1.13/rime-wanxiang-base.zip)，不要解压。
2. 下载[与本版匹配的独立简体语法文件](https://github.com/OrdChaos/RIME-LMDG.snapshot/releases/download/20261204151814/wanxiang-lts-zh-hans.gram)，无需解压。若直链失效，从 [FuyaoRime 2026-12-05 归档](https://github.com/skyrocketingHong/FuyaoRime/releases/download/v20261205/fuyaorime-20261205.zip)中只解压根目录的 `wanxiang-lts-zh-hans.gram`，不要把整个归档交给文件选择器。
3. 打开 **万象中文输入 → 从已校验的文件安装**，先选 Base ZIP，再选 `.gram` 文件。不要选当前 LTS 的同名文件或 `.dlm`。两份文件都存到手机时，下载前建议预留约 1.2 GB 可用空间（包括安装所需空间）。若采用归档方式，建议在电脑上解压后只把所需文件复制到手机。

| 文件 | 字节数 | SHA-256 |
| --- | ---: | --- |
| `rime-wanxiang-base.zip` | 26,197,573 | `2a94c48aa51eab2de20b4fdc89e065c05c828875b2bb3336a680f7c140ef088d` |
| `wanxiang-lts-zh-hans.gram` | 382,250,028 | `f01ab9c6343840d5e0a65f1397e1150e6d82a4c4521070a5264dfd7d59fe6aa7` |

两份独立下载文件已于 2026-12-09（UTC）在电脑上完整下载，且大小和 SHA-256 均与本版固定值一致。此核对不代表 Android 安装测试通过。

## 确认预览版

Preview 2 和 Preview 3 的应用信息均可能显示 **MIANCAK (Debug) 0.3.4**。若启动页入口可见，Preview 3 显示可随页面滚动的 **开启万象输入**；Preview 2 显示固定在顶部的 **万象中文输入**。设置里的名称不能区分版本，启动页入口已隐藏也不能单独用来确认版本。若用的是 Preview 2，请看[该版本的手动说明](PREVIEW_2_WANXIANG_SETUP.md)；它的语法文件不能和本版互换。本说明也不适用于单独的 **MIANCAK (Wanxiang Test)**。不要为确认版本而卸载键盘或清除数据。
