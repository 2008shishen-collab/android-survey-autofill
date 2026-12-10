# Android Survey Autofill / 安卓端多平台 H5 问卷与测验自动填写助手

**English Summary**
A lightweight (~300KB APK), zero-Gradle Android WebView container for H5 surveys and quizzes. Built-in Camera2 + ZXing QR scanning, multi-platform DOM adapters (Wenjuanxing / Tencent Survey / Jinshuju / Exam & MikeCRM / generic H5 fallback), and a two-tier answering engine (**local JSON knowledge base → OpenAI-compatible LLM majority voting with reasoning fallback**). Designed to be AI-friendly: clone and ask your AI coding assistant (Claude Code / Cursor / Codex / Antigravity) to deploy using [`AGENTS.md`](./AGENTS.md).

**中文简介**
一个极简、无 Gradle 依赖的 Android WebView 问卷/测验辅助工具（约 300KB APK）：内置 Camera2 + ZXing 扫码与全屏 WebView 容器，打开 H5 问卷后自动识别平台并注入脚本，按 **本地题库优先 → 大模型三票多数决 + 推理兜底** 的两级策略完成勾选校验，并由用户自主决定何时提交。

> **Disclaimer / 免责声明**：This project is for educational, Android WebView scripting, and authorized form-testing research only. 本项目仅用于 Android WebView 脚本注入、Camera2/ZXing 扫码及自动化表单测试的技术学习与研究。请严格遵守相关平台条款与使用场景规定，勿用于违规用途；使用本项目产生的任何后果由使用者自行承担。

---

## 支持平台（内置适配器 + 通用 H5 兜底）

脚本 [`assets/answer.js`](./assets/answer.js) 采用**多平台适配器架构（Adapter Registry）**，按优先级自动匹配：

| 优先级 | 平台 / 适配器 | 适配方式 | 覆盖范围 |
|---|---|---|---|
| 1 | **问卷星（`wjx`）** | 专项 DOM 契约（真机实测） | `wjx.cn` / `wjx.com` / `wjx.top` 单选、多选、姓名、解析回收 |
| 2 | **腾讯问卷（`txwj`）** | 专项适配器 | `wj.qq.com` 常见单选/多选卡片结构 |
| 3 | **金数据（`jinshuju`）** | 专项适配器 | `jinshuju.net` / `jinshuju.com` 表单字段与 AntD 选项 |
| 4 | **考试星 / 麦客（`exam_mike`）** | 专项适配器 | `kaoshixing.com` / `mikecrm.com` / `mike-x.com` |
| 5 | **通用 H5 表单（`generic`）** | 自动兜底 | 任意基于原生 `radio/checkbox`、`ARIA`、ElementUI / Vant / AntDesign / WeUI 的自建 H5 问卷与考试页 |

> **说明**：
> - 支持**无 A/B/C 前缀的选项**（自动按顺序映射为 `A–H`，最多支持 8 个选项），并兼容 React / Vue 受控输入框填表。
> - 若目标问卷强制依赖**微信 / 企业微信 OAuth 内部免登**或人脸/滑块强校验，内置 WebView 无法绕过登录。

---

## 核心特性

- **极简无打扰界面**：启动即进入扫码，识别后全屏载入页面；**长按左上角透明区域（56dp）** 呼出隐藏菜单（重新执行 / 设置 / 答案库 / 二维码图片 / 输入链接 / 查看日志）。
- **两级答题引擎**：
  1. **本地题库（`kb.json`）**：题干关键词正则匹配，毫秒级命中。
  2. **大模型兜底**：兼容 DeepSeek 及任意 OpenAI Chat Completions 接口；支持 3 次采样多数投票，意见不一致时自动升级推理模型；支持在设置中粘贴参考资料原文提升专有题准确率。
- **可控作答节奏与人工提交**：每题随机停顿并偶尔滚动回看，默认**不自动提交**，由用户在页面底部自行点击提交。
- **解析回收（可选）**：提交后若结果页出现「查看答题解析 / 查看解析」，自动提取正确答案并回填到本地 `kb.json`。
- **超轻量构建**：无需 Android Studio / Gradle，单脚本 `./build.sh` 直接通过 `aapt2 + javac + d8 + zipalign + apksigner` 出包。

---

## 推荐：用 AI 助手一键部署

如果你使用 **Claude Code / Cursor / Codex / Antigravity** 等 AI 编程工具，克隆本仓库后，直接把下面这段提示词发给 AI，它会自动读取仓库里的 [`AGENTS.md`](./AGENTS.md) 完成环境检查、编译和真机安装：

```text
请先阅读当前仓库的 AGENTS.md 和 README.md，然后帮我完成部署：
1. 检查本机是否已安装 JDK 17、Android SDK（build-tools 34 与 android-34）以及 adb；如果缺少，先告诉我或帮我安装配置环境变量。
2. 如我需要修改桌面应用名称或包名，先问我确认；否则保持默认即可。
3. 运行 ./build.sh 编译生成 build/wjauto.apk。
4. 检查 adb devices 是否连上了我的安卓手机；连上后用 adb install -r build/wjauto.apk 安装，并指导我在 App 内（长按左上角 -> 设置）填入我的 API Key。
5. 注意：不要把我的 API Key、姓名、题库或 keystore 写进代码或提交到 git。
```

### 如果遇到小众平台需要专项调优

当某个页面命中 `generic` 通用兜底但选项点击或题干提取不够准时，直接把下面提示词发给 AI：

```text
请阅读 AGENTS.md 中的适配器接口规范，在 assets/answer.js 的 ADAPTERS 中新增一个【平台名称】专项适配器，
并按需在 AndroidManifest.xml 中添加对应域名。以下是我从该平台抓取的一道单选和一道多选 HTML 结构：
（粘贴 DOM 源码）
```

---

## 手动构建与安装

### 环境要求

- **JDK 17**（注意：JDK 21 的编译产物配合 Android build-tools 34 的 `d8` 可能在 `InnerClasses` 上触发 NPE；`build.sh` 会自动探测并切换到 JDK 17）
- **Android SDK**：已安装 `build-tools;34.0.0` 和 `platforms;android-34`
- **ADB**（用于真机安装与调试）

### 编译与安装

```bash
chmod +x build.sh
./build.sh
adb install -r build/wjauto.apk
```

脚本会自动探测 `ANDROID_HOME` / `ANDROID_SDK_ROOT` 与 `JAVA_HOME`，并在本地生成调试签名 `keystore/debug.jks`（已被 `.gitignore` 忽略）。如需使用自己的正式签名，可通过环境变量指定：

```bash
KEYSTORE_PATH=keystore/release.jks KEY_ALIAS=mykey KEYSTORE_PASS=xxx KEY_PASS=xxx ./build.sh
```

---

## 使用说明

1. **配置 API Key（首次必做）**：
   - **长按屏幕左上角 56dp 区域**呼出菜单 → 点击 **「设置」**。
   - 填入你的 DeepSeek（或任意 OpenAI 兼容服务商的）`API Key`；如需切换模型服务商，可一并填写 `API 接口地址`、`对话模型` 和 `推理兜底模型`。
   - 按需填写「默认填报姓名」与「参考资料」。
2. **进入问卷的方式**：
   - **直接扫码**：打开 App 对准任意 H5 问卷二维码。
   - **相册图片**：长按左上角 →「二维码图片」。
   - **系统分享**：在其他 App 中将问卷链接或二维码图片分享到「问卷助手」。
   - **手动输入**：长按左上角 →「输入链接」，粘贴任意 H5 URL（或问卷星活动 ID）。
3. **查看命中的平台适配器**：
   - 长按左上角 →「查看日志」，首行会显示 `[平台] 命中适配器: 问卷星 (wjx)` 或 `通用H5表单 (generic)`。
4. **导入/编辑题库**：
   - 长按左上角 →「答案库」，按 JSON 数组格式编辑（参考 [`assets/kb.example.json`](./assets/kb.example.json)）：
     ```json
     [
       { "kw": "纯水的沸点是多少", "ans": "B" },
       { "kw": "太阳系八大行星", "ans": "ABC" }
     ]
     ```
   - 运行期题库保存在 `/sdcard/Android/data/com.example.wjauto/files/kb.json`。

---

## 调试与验收命令

```bash
# 只填不交（安全测试，拦截提交按钮）
adb shell am start -a android.intent.action.VIEW \
  -d "https://ks.wjx.com/vm/YOUR_ACTIVITY_ID.aspx" \
  -n com.example.wjauto/.MainActivity \
  --ez nosubmit true

# 测试其他平台链接（同样只填不交）
adb shell am start -a android.intent.action.VIEW \
  -d "https://wj.qq.com/s2/YOUR_SURVEY_ID/" \
  -n com.example.wjauto/.MainActivity \
  --ez nosubmit true

# 查看相机预览与解码尺寸协商日志
adb logcat -c && adb shell am start -n com.example.wjauto/.MainActivity
adb logcat -d -s qr:*
```

---

## 目录结构

```text
AndroidManifest.xml                       清单（权限、多平台问卷链接与分享入口）
src/com/example/wjauto/MainActivity.java  全屏 WebView 容器、JS 桥、隐藏菜单与设置
src/com/example/wjauto/QrScanActivity.java Camera2 预览 + ZXing 实时解码
src/com/example/wjauto/Qr.java            静态图片二维码解码
src/com/example/wjauto/Llm.java           OpenAI 兼容大模型客户端（A-H、三票投票 + 推理兜底）
assets/answer.js                          多平台适配器架构注入脚本
assets/kb.json                            默认空题库
assets/kb.example.json                    题库格式示例
libs/core-3.5.3.jar                       ZXing Core 3.5.3（Apache-2.0）
build.sh                                  无 Gradle 离线构建脚本
AGENTS.md                                 给 AI 编程助手的部署与维护指南
```

---

## 开源许可与第三方依赖

- 本项目源码采用 [MIT License](./LICENSE)。
- 内置依赖 `libs/core-3.5.3.jar` 来自 [ZXing](https://github.com/zxing/zxing)（Apache License 2.0）。
