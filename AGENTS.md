# AGENTS.md — AI 部署与维护指南

本文档面向 AI 编程助手（Claude Code、Codex、Cursor、Antigravity 等），用于帮助用户快速完成本项目的环境搭建、个性化配置、构建打包、真机安装与多平台适配。

## 1. 项目概览

- **架构**：Android 原生轻量壳（无 Gradle、无 AndroidX），内置 Camera2 + ZXing 扫码与全屏 `WebView`。页面加载完成后延迟 1.2 秒注入 `assets/answer.js`，自动匹配平台适配器，通过 `WJAuto` JS 桥调用本地题库与 OpenAI 兼容大模型。
- **默认包名**：`com.example.wjauto`
- **默认应用名**：`问卷助手`（位于 `AndroidManifest.xml` 的 `android:label`）
- **核心文件**：
  - `src/com/example/wjauto/MainActivity.java`：全屏 WebView、UA、隐藏菜单（左上角 56dp 长按）、配置页与 `WJAuto` 桥。
  - `src/com/example/wjauto/QrScanActivity.java`：Camera2 预览（预览尺寸与 YUV 解码尺寸分离 + `configureTransform()` 竖屏矩阵修正）+ ZXing 解码。
  - `src/com/example/wjauto/Qr.java`：从相册/分享图片解码二维码。
  - `src/com/example/wjauto/Llm.java`：OpenAI Chat Completions 客户端（默认 DeepSeek，支持 A–H 最多 8 选项，3 票多数决 + 推理模型兜底）。
  - `assets/answer.js`：多平台适配器（`wjx`、`txwj`、`jinshuju`、`exam_mike`、`generic`）、无字母选项自动映射、React/Vue 原生 setter 填表与解析回收。
  - `assets/kb.json`：内置初始题库（默认 `[]`）；运行期优先读取 `/sdcard/Android/data/<package>/files/kb.json`。
  - `build.sh`：离线手工编译链 `aapt2 → javac → d8 → zipalign → apksigner`。

## 2. 构建环境硬约束（避坑必看）

1. **必须使用 JDK 17**：
   - JDK 21+ 的 `javac` 产物配合 Android `build-tools 34` 的 `d8` 会触发 `InnerClasses` NPE（`Cannot invoke "String.length()"`）。
   - `build.sh` 已内置 JDK 17 自动探测与切换；若本机未安装 JDK 17，请先安装并配置 `JAVA_HOME`。
2. **Android SDK 组件**：
   - 需要 `platforms;android-34`（`android.jar`）与 `build-tools;34.0.0`（含 `aapt2`、`d8`、`zipalign`、`apksigner`）。
   - 若未安装，可用 `sdkmanager "platforms;android-34" "build-tools;34.0.0"` 安装，或设置 `ANDROID_HOME`。
3. **不要引入 Gradle**：
   - 保持单脚本 `./build.sh` 轻量构建，无需生成 Gradle 工程。
4. **签名与隐私红线**：
   - `build.sh` 首次运行会自动生成 `keystore/debug.jks`（已被 `.gitignore` 忽略）。
   - **切勿**将用户的 API Key、真实姓名、私有题库或 `.jks` 签名文件写入源码并提交到 Git。引导用户在安装后的 App 设置页面中填写 API Key 与姓名。
   - 若用户覆盖安装时提示签名冲突，先保留同一份 `keystore/*.jks`，或提示用户先 `adb uninstall com.example.wjauto` 再安装。

## 3. 标准部署与验收流程

引导或代替用户依次执行：

```bash
# 1. JS 语法检查（可选）与构建 APK
node --check assets/answer.js
chmod +x build.sh
./build.sh

# 2. 检查手机连接并安装
adb devices
adb install -r build/wjauto.apk

# 3. 验证打开即进入扫码
adb shell am start -n com.example.wjauto/.MainActivity

# 4. 检查相机尺寸协商日志（期望 preview 贴合屏幕长宽比、analyze <= 1280）
adb logcat -d -s qr:*

# 5. 可选：使用测试链接验证只填不交（不会提交真实答卷）
adb shell am start -a android.intent.action.VIEW \
  -d "https://ks.wjx.com/vm/<ACTIVITY_ID>.aspx" \
  -n com.example.wjauto/.MainActivity \
  --ez nosubmit true
```

调试 Intent Extra：
- `--ez nosubmit true`：仅填写并拦截提交。
- `--ez strict true`：有未确定项或校验不一致时停止。
- `--ez badkey true`：模拟模型调用失败。

## 4. JS ↔ Java 桥契约（`WJAuto`）

- `WJAuto.log(msg)`：写入内存日志（长按左上角 → 查看日志）。
- `WJAuto.status(msg)`：更新状态；仅包含「完成」或「已填完」时弹出 Toast。
- `WJAuto.ask(payloadJson)`：**同步调用**大模型，输入 `{"q":"题干","o":["A、..."],"m":false}`，返回大写选项字母串（范围 `A–H`，如 `"B"` 或 `"ABC"`）。
- `WJAuto.mergeKb(pairsJson)`：将解析页回收的正确答案去重合并到本地 `kb.json`。

## 5. 多平台适配器接口规范（`assets/answer.js`）

`assets/answer.js` 中的 `ADAPTERS` 数组按优先级依次匹配：`[WjxAdapter, TxwjAdapter, JinshujuAdapter, ExamMikeAdapter, GenericAdapter]`。

新增或修改某个平台适配器时，只需实现以下对象并插入 `GenericAdapter` 之前：

```js
var MyPlatformAdapter = {
  id: "my_platform",
  name: "平台中文名",
  match: function (url, doc) { return /example\.com/i.test(url); },
  questions: function () { /* 返回题目块数组 */ },
  stemOf: function (blk) { /* 返回题干文本 */ },
  isMulti: function (blk) { /* 返回 boolean 是否多选 */ },
  rows: function (blk) { /* 返回选项节点数组 */ },
  rowText: function (row, idx) { /* 返回选项文案，可无 A/B/C 前缀 */ },
  rowChecked: genericRowChecked, // 或自定义选中判断
  setRow: genericSetRow,         // 或自定义点击+回读校验
  // 可选覆盖：fillName(name), findSubmit()
};
```

注意事项：
1. **切勿破坏 `WjxAdapter`**：保持 `.field[topic]` / `.topichtml` / `.ui-radio` / `.ui-checkbox` 原有逻辑不变。
2. 如需让系统浏览器点击链接时直接唤起本 App，在 `AndroidManifest.xml` 的 `ACTION_VIEW` 中追加 `<data android:scheme="https" android:host="目标域名" />`。
3. 保持产品默认行为为**人工点击提交**（`autoSubmit` 默认 `false`），除非用户明确要求修改。
