<div align="center">

# Buddy Pad

**为 Android 平板与手机打造的 AI 悬浮窗工作台**

A tablet-first floating AI agent overlay & multi-tab workspace built on top of [Buddy](https://github.com/ghorbelhamdi/buddy-android).

<p>
  <a href="https://github.com/xyasqks-eng/buddy_pad/releases/latest"><img src="https://img.shields.io/github/v/release/xyasqks-eng/buddy_pad?style=for-the-badge&color=6366F1&label=Release" alt="Latest Release"></a>
  <a href="https://github.com/xyasqks-eng/buddy_pad/releases"><img src="https://img.shields.io/github/downloads/xyasqks-eng/buddy_pad/total?style=for-the-badge&color=10B981&label=Downloads" alt="Downloads"></a>
  <a href="https://github.com/xyasqks-eng/buddy_pad/stargazers"><img src="https://img.shields.io/github/stars/xyasqks-eng/buddy_pad?style=for-the-badge&color=F59E0B&label=Stars" alt="Stars"></a>
  <img src="https://img.shields.io/badge/Android-11%2B%20%7C%20ARM64-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 11+">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache_2.0-3B82F6?style=for-the-badge" alt="Apache-2.0"></a>
</p>

<p>
  <a href="https://github.com/xyasqks-eng/buddy_pad/releases/latest"><b>⬇ 下载最新 APK / Download APK</b></a>
  ·
  <a href="#中文简介">中文</a>
  ·
  <a href="#english">English</a>
  ·
  <a href="https://github.com/ghorbelhamdi/buddy-android">上游项目 Upstream</a>
</p>

<br>

<img src="docs/screens/pad-overlay-lecture.jpg" alt="Buddy Pad floating overlay over an online control theory lecture" width="96%">
<br>
<sub>边看网课边用半透明悬浮窗实时提问：离线 KaTeX 公式、快捷对话切换、自动配图、常驻「复制 / 划选」与额度显示</sub>

</div>

<br>

<table>
  <tr>
    <td width="50%" align="center">
      <img src="docs/screens/pad-workspace-effort.jpg" alt="Buddy Pad tablet workspace with effort slider and Obsidian Prism UI"><br>
      <sub><b>平板主工作台 + Effort 滑条</b><br>可折叠侧边栏 · 浅水额度瓶 · 像素陪伴</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/screens/pad-overlay-sidebyside.jpg" alt="Side-by-side floating overlay over another AI app"><br>
      <sub><b>任意应用上层随手追问</b><br>半透明悬浮窗不挡主界面 · 一键复制/划选</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <img src="docs/screens/pad-usage-heatmap.jpg" alt="Token usage heatmap and live quota dashboard"><br>
      <sub><b>Token 热力图 + 实时额度监控</b><br>每日/每周/累计活动统计 · 5h/周额度重置总览</sub>
    </td>
    <td width="50%" align="center">
      <img src="docs/screens/pad-auto-plot-nyquist.jpg" alt="Auto-generated matplotlib Nyquist plot"><br>
      <sub><b>自动画图直观对照</b><br>本地 Python / matplotlib 实时出图</sub>
    </td>
  </tr>
</table>

---

## 中文简介

**Buddy Pad** 是基于开源项目 [ghorbelhamdi/buddy-android](https://github.com/ghorbelhamdi/buddy-android) 深度魔改的 **Android 平板/大屏增强版**。无需电脑、无需 Root、无需 API Key，直接在本地 Linux 容器里运行 **Codex / Claude Code / Antigravity / OpenCode / Grok / Copilot / Pi** 等 AI Agent，一边看网课、读 PDF、刷题或写代码，一边用悬浮窗随时截图提问、复制公式、操作手机。

> 如果这个项目帮到了你的平板学习/效率体验，欢迎点一个 **Star ⭐** 支持继续迭代！

### 相比上游 Buddy，Buddy Pad 新增/重构了什么？

| 模块 | 核心增强 |
|---|---|
| **悬浮窗体验** | 平板单窗口架构，**顶栏与收起态空白栏自由拖动**（自动记忆位置、双击复位右下角）；**左上角角标拖手直接缩放**宽高；**三档透明度**（100% / 78% / 55%）持久化记忆；**弹软键盘不再藏掉对话**；按对话 ID **独立保存/恢复滚动位置**，切换对话不乱跳 |
| **悬浮窗附件与复制** | `+` 按钮弹出独立浮层卡片（**相册照片 / 选择文件 / 框选截屏**），不挤压输入框；粘贴图片直接留在悬浮窗待发区不跳主 App，支持圆角缩略图预览；每条回复常驻 **[复制] [划选]** 胶囊按钮，打开划选或选择器时悬浮窗**自动隐身让开**，关闭原样恢复 |
| **公式与代码** | 内置离线 **KaTeX 公式渲染**（`$...$` / `$$...$$`），网课/考研公式直观可读；带边框的代码块卡片，支持复制、保存、展开 |
| **平板多标签工作区** | 可折叠 ChatGPT 风格侧边栏（秒切对话、一键新建）；支持分组、置顶、星标、搜索、归档、批量管理与导出；右侧可调宽分屏预览（副对话 / 网页 / 文档） |
| **模型切换与协作** | 模型/推理强度浮层快切卡 + 两段式 **Effort 滑条**；4 角色 / 3 层级多模型协作路由（Brain / Hand / Reviewer）；支持 **Autopilot** 自动执行模式 |
| **键盘与性能** | 蓝牙/外接键盘适配（`Enter` 发送、`Shift+Enter` 换行，空输入框退格不误关窗口）；后台虚拟屏默认 **720p / 160dpi** 更省资源；草稿与附件持久化防丢失 |
| **额度与统计** | 内置 Codex 5h 重置显示与 Antigravity 额度监控弹窗；**Usage & Tokens** 热力图与每日统计面板 |
| **Obsidian Prism UI** | 光学棱镜玻璃卡片、浅水额度瓶、阻尼弹簧动效与像素陪伴栏（可在设置中按需启用） |

### 安装方式

1. 前往 [Releases](https://github.com/xyasqks-eng/buddy_pad/releases/latest) 下载最新的 `buddy-pad-*.apk`（Android 11+，64 位 ARM）。
2. 安装后按首次启动引导开启无障碍服务并登录任意你常用的 Agent（如 OpenCode 免费模型、Codex、Claude Code、Antigravity 等）。
3. 后续版本可在仓库 Release 页直接覆盖安装（同签名，不丢对话数据）。

---

## English

**Buddy Pad** is a tablet-first fork of [ghorbelhamdi/buddy-android](https://github.com/ghorbelhamdi/buddy-android) designed for heavy floating-window workflows on Android tablets and phones (tested on Xiaomi Pad 6 Pro & Xiaomi 15).

Run **Claude Code, Codex, Antigravity, OpenCode, Grok, Copilot, or Pi** locally on your Android device — no PC, no root, no adb required — while keeping lectures, PDFs, or browsers fully usable underneath.

### Highlights over Upstream Buddy

- **Overhauled Floating Overlay** — Free drag on header & minimized bar (persisted per dp, double-tap to reset corner), top-left corner drag-to-resize, 3-level persisted opacity (`100% / 78% / 55%`), chat stays visible above soft keyboards, and per-chat scroll position restoration so switching conversations never loses your place.
- **No-Jump Attachments & Easy Copy** — Floating `+` popover (`Photo Picker / Files / Crop Screenshot`) without shifting the composer, inline image thumbnails, clipboard image paste without jumping to the main app, and always-visible `[Copy] [Select]` pills under every reply (the overlay auto-hides while selection/picker modals are open and restores right back).
- **Offline KaTeX & Code Cards** — Native offline LaTeX math rendering (`$...$` / `$$...$$`) and bordered code-block cards with copy, save, and expand actions.
- **Tablet Multi-Tab Workspace** — Collapsible sidebar, chat groups/search/pin/star/archive/export, and resizable split panes for side chats, web pages, and documents.
- **Multi-Model Routing & Effort Slider** — Quick model/effort switcher with a two-stage effort slider, multi-role collaboration routing (`brain / hand / reviewer`), and Autopilot mode.
- **Hardware Keyboard & Efficiency** — External/Bluetooth keyboard support (`Enter` to send, `Shift+Enter` for newline), lightweight `720p/160dpi` background virtual displays by default, persistent drafts & attachments, and token usage heatmap + quota sheet.
- **Obsidian Prism Optical UI** — Faceted translucent glass cards, shallow-water quota vial, damped-spring motion, and pixel companion bar.

### Download & Install

Grab the latest signed APK from [GitHub Releases](https://github.com/xyasqks-eng/buddy_pad/releases/latest) (Android 11+, arm64-v8a). Subsequent releases share the same CI signing key for seamless in-place updates.

### Build from Source

CI builds the signed release APK automatically on pushes to `main` and `v*` tags via GitHub Actions (`.github/workflows/build.yml`). To build locally with Gradle:

```bash
git clone --recursive https://github.com/xyasqks-eng/buddy_pad.git
cd buddy_pad
./gradlew assembleGithubRelease
```

> Full upstream documentation (agents, rules, schedules, MCP tools, background mode): see [docs/GUIDE.md](docs/GUIDE.md).

---

## Credits & License

- Built on top of **[buddy-android](https://github.com/ghorbelhamdi/buddy-android)** by [@ghorbelhamdi](https://github.com/ghorbelhamdi) — huge thanks for the original app and architecture.
- Licensed under the **Apache License 2.0** — see [LICENSE](LICENSE).
