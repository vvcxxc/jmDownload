<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="112" alt="JM Downloader">
</p>

<h1 align="center">JM Downloader</h1>

<p align="center">
  <strong>禁漫天堂 / JMComic / 18comic 本子下载器 · Android</strong><br>
  输入 JM 车号 → 后台下载 → 自动打包 ZIP → 内置离线阅读器。支持多章节按章选择、折叠展开和批量下载。
</p>

<p align="center">
  <a href="https://github.com/vvcxxc/jmDownload/releases/latest"><img alt="Download APK" src="https://img.shields.io/github/v/release/vvcxxc/jmDownload?label=Download%20APK&logo=android&logoColor=white"></a>
  <a href="https://github.com/vvcxxc/jmDownload/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/vvcxxc/jmDownload/total?label=downloads"></a>
  <a href="https://github.com/vvcxxc/jmDownload/stargazers"><img alt="GitHub stars" src="https://img.shields.io/github/stars/vvcxxc/jmDownload?style=social"></a>
  <a href="https://github.com/vvcxxc/jmDownload/forks"><img alt="Forks" src="https://img.shields.io/github/forks/vvcxxc/jmDownload?style=social"></a>
  <a href="https://github.com/vvcxxc/jmDownload/issues"><img alt="Issues" src="https://img.shields.io/github/issues/vvcxxc/jmDownload"></a>
  <a href="https://github.com/vvcxxc/jmDownload/actions/workflows/android-release.yml"><img alt="Build" src="https://github.com/vvcxxc/jmDownload/actions/workflows/android-release.yml/badge.svg"></a>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white">
</p>

<p align="center">
  <a href="https://github.com/vvcxxc/jmDownload/releases/latest"><b>⬇️ 下载 APK</b></a>
  &nbsp;·&nbsp;
  <a href="README_EN.md">English README</a>
  &nbsp;·&nbsp;
  <a href="#-使用手册">使用手册</a>
  &nbsp;·&nbsp;
  <a href="#-常见问题">常见问题</a>
  &nbsp;·&nbsp;
  <a href="CHANGELOG.md">更新记录</a>
</p>

<p align="center">
  ⭐ 如果这个项目对你有帮助，欢迎点一个 <b>Star</b>，让更多人发现它。
</p>

## 📥 直接下载 APK

**[下载最新版本 APK](https://github.com/vvcxxc/jmDownload/releases/latest)**

- Release 页面：[github.com/vvcxxc/jmDownload/releases](https://github.com/vvcxxc/jmDownload/releases)
- Release 附件：`JMComic-<tag>.apk`，约 2.7 MB
- 安装：允许“未知来源”安装即可

> **这是什么？** 这是一个 **Android 手机 App**，不是 QQ Bot。  
> `main` 分支是 Android 下载器；原来的 QQ Bot 代码保留在 `qqbot` 分支。

## ✨ 功能

- **车号输入**：支持纯数字、`JM350234`、带空格、链接、逗号/分号分隔多个车号，以及从文本中提取。
- **后台下载**：前台服务 + 通知栏进度，退到后台/锁屏继续；可配置并发数（默认 3）；遇到 421/5xx/超时等临时错误自动重试。
- **自动打包**：单章节本打包成 `JM{车号}-{标题}.zip`；多章节本按章节分别下载并打包成独立 zip；API 章节图片为空时自动回退 HTML 线路。
- **保存位置**：Android 10+ 默认 `Downloads/JMComic`，也支持 SAF 自选文件夹；Android 9 及以下需手动选一次。
- **搜索**：支持标题/作者关键词和 JM 号搜索，封面用库的 `/media/albums/{车号}_3x4.jpg` 规则兜底，通常都能显示缩略图；可长按多选批量加入下载列表；长按作者标签可直接搜索该作者；搜索封面支持多 CDN 镜像自动回退；排队/下载中的条目按钮会变成「取消」，可直接撤销该本未完成章节。
- **任务管理**：全部 / 未读 / 已下载 / 下载中 / 下载失败筛选，列表显示封面、标题和作者标签；多章节本支持折叠/展开章节、固定高度章节区滚动、合集一键删除，重复车号校验、失败重试、暂停/继续、批量删除。
- **本地导入**：从手机目录多选 zip 导入任务列表；自动按文件名自然排序，忽略 `__MACOSX` 等垃圾文件。
- **内置阅读器**：翻页 / 条漫模式、底部缩略图、页码滑块、页码跳转、长按保存单页、记忆上次阅读页。
- **封面与日志**：任务封面预览；日志自动清理且限制文件大小。
- **小体积 Release**：R8 + 资源压缩，Release APK 约 **2.7 MB**。

## 🚀 快速上手

1. **安装**：从 [Releases](https://github.com/vvcxxc/jmDownload/releases/latest) 下载 `JMComic-<版本>.apk`，允许“未知来源”后安装。
2. **首次打开**：Android 13+ 会请求通知权限（用于显示下载进度）；Android 10+ 默认保存到 `Downloads/JMComic`，也可以到「设置」里改目录。
3. **添加任务**：在列表页输入框输入车号（如 `350234`、`JM350234`），点「添加」或键盘上的完成键。支持一次粘贴多个车号/链接。
4. **等待完成**：添加后会自动切到「下载中」Tab；下载、打包完成后任务会出现在「已下载」Tab。
5. **阅读或取文件**：点已完成的任务卡片用内置阅读器阅读；zip 同时保存在你选择的目录里。

## 📖 使用手册

### 1. 主界面

```text
┌─────────────────────────────────────┐
│ 列表                       设置  选择 │
├─────────────────────────────────────┤
│ JM [ 输入车号 / 粘贴链接 ]      [添加] │
├─────────────────────────────────────┤
│ 全部   未读   已下载   下载中   下载失败 │
├─────────────────────────────────────┤
│ [封面] JM350234 · 标题                  │
│        作者A  作者B                    │
│        已完成，共 42 页    重试  删除   │
│                                     │
│                ……任务列表……             │
├─────────────────────────────────────┤
│              列表          搜索        │
└─────────────────────────────────────┘
```

| 控件 | 功能 |
| --- | --- |
| 顶部「设置」 | 打开设置弹窗：保存位置、本地导入、并发数、背景、主题色、规则说明、日志。 |
| 顶部「选择」 | 有任务时出现，进入多选模式；可以全选、移动、批量删除。 |
| 输入框 | 左侧固定显示 `JM`，默认弹出数字键盘；单行输入，粘贴链接/长文本也会保留完整内容。 |
| 「添加」 | 解析输入并创建下载任务；输入为空时按钮不可点。添加后自动跳到「下载中」Tab。 |
| 五个筛选 Tab | 切换任务列表的显示范围，右上角数字是各分类数量；规则见下方第 3 节。 |
| 任务卡片 | 已下载完成的任务点一下打开阅读器；未完成的任务点击无反应。长按任意任务进入多选。 |
| 底部「列表」 | 任务列表页（输入、筛选、下载管理）。 |
| 底部「搜索」 | 打开关键词 / JM 号搜索页。 |

> 添加成功或部分成功时输入框会自动清空；如果全部失败，也会清空并弹出具体原因。失败提示会通过底部 Snackbar 显示。

### 2. 输入框匹配规则

输入框支持纯数字、JM 前缀、站内链接、分隔符批量、粘连 JM 号和普通文本提取。解析时按下面的优先级匹配：

1. **JM 前缀**（最优先）：`JM` 不区分大小写，和数字之间可以有空格，数字至少 3 位。
   - `350234` → `350234`
   - `JM350234`、`jm350234` → `350234`
   - `JM 350234` → `350234`
2. **链接路径**：识别 `photo`、`photos`、`album`、`albums` 后面跟的数字。
   - `https://example.com/photo/412038` → `412038`
   - `https://example.com/albums/412038/` → `412038`
3. **链接参数**：识别 `?id=` 或 `&id=` 后面的数字。
   - `https://example.com/album?id=412038` → `412038`
4. **普通文本提取**：以上都没匹配到时，把文本里的所有数字按出现顺序拼成一个编号。
   - `老师们东方绀珠传游玩12次撞残50次重开558次成功通关` → `1250558`
   - 因此纯数字输入实际上就是“文本提取”的特例。

**多个车号**

- 用中英文逗号、分号或顿号分隔：`350234, JM350235; JM 350236` → `350234`、`350235`、`350236`。
- 空格或换行分隔时，如果每一段都是纯数字/JM 号，也会拆成多本：`11111 2222222`、`JM 11111\nJM 2222222`。
- 每一段都可以是纯数字、JM 前缀或链接，顺序不限。
- 多个带 `JM` 的编号粘在一起会自动拆分：`JM428980JM433633JM435515` → `428980`、`433633`、`435515`。
- 同一段输入里的重复编号只添加一次：`123456, 123456` → `123456`。
- 如果空格分隔的文字里夹着描述词，仍然按“文本提取”处理，把所有数字拼成一个编号；纯车号批量输入请用逗号/分号或保证每一段都是有效车号。

**边界与注意事项**

- 纯数字 / 文本提取至少需要 3 位数字；`12`、`hello`、空输入都会提示“识别不到车号”。
- 按分隔符拆开后，**只要有一段完全识别不到编号**，整段输入会退回“提取所有数字拼成一个编号”的规则。例如 `350234, abc` 只会得到 `350234` 一个任务。批量输入时请确保每一段都是有效车号。
- 输入框虽然默认是数字键盘，但仍然可以直接粘贴链接或整段文字；手动输入纯数字最方便，左侧的 `JM` 只是视觉提示，不会自动拼进输入内容。要输入逗号、字母或链接时建议直接粘贴。

**重复任务怎么处理**

| 已存在的任务状态 | 再次添加同一车号时 |
| --- | --- |
| 已完成 | 跳过，提示 `JMxxx 已下载完成`。 |
| 排队中 / 下载中 / 打包中 / 已暂停 | 跳过，提示 `JMxxx 已在列表中`。 |
| 下载失败 | 不新建任务，直接把原任务重置为排队并重新下载。 |

一次添加多个时，会汇总提示，例如“添加 2 个，JM350236 已下载完成”。部分成功不会回滚已经添加的任务。

### 3. 任务 Tab 与列表操作

| Tab | 显示内容 |
| --- | --- |
| 全部 | 只显示**已完成**和**下载失败**的任务，不显示排队中/下载中/打包中/已暂停；Tab 数字按作品数统计，多章节作品算一本。 |
| 未读 | 已完成但还没打开过的任务（`currentPage` 为空）。进入该 Tab 时会固定当前未读列表，阅读返回后位置不会跳动。 |
| 已下载 | 所有已完成任务，包括“部分图片失败但已打包保存”的任务。 |
| 下载中 | 排队中、下载中、打包中和已暂停的任务；已暂停的任务排在最后。 |
| 下载失败 | 下载失败的任务，以及已完成但有图片下载失败的任务。 |

**任务卡片上的按钮**

| 按钮/区域 | 功能 |
| --- | --- |
| 封面 | 有封面缓存时显示；点封面可全屏预览，点任意处关闭。 |
| 标题 / 作者标签 | 标题下方显示作者标签（最多 3 个，其余显示 `+N`）；长按标题或作者标签会复制对应文字并提示“已复制”。普通点击标题区域在已下载状态下打开阅读器。 |
| 「重试」 | 任务失败，或已完成但有图片失败时出现；旧 zip 会先删除，再把该本重新排队下载并打包。 |
| 「下载」 | 仅在任务已暂停时出现，继续该任务。 |
| 「暂停」 | 排队中、下载中、打包中时出现；暂停后会回到「下载中」Tab 末尾。 |
| 「删除」 | 弹出确认框：有 zip 时可选择「只删任务」或「连文件一起删」；后者不可恢复。 |
| 进度条 | 下载中显示已完成页数比例；打包阶段显示不确定进度条。 |
| 「未读」角标 | 已完成但从未打开；打开阅读器并记录页码后消失。 |
| 高亮边框 | 最近一次阅读的任务会用主题色描边，方便继续阅读。 |

**多章节作品**

当一个本子包含多个章节时，列表里显示一个作品卡片，而不是把章节平铺成一堆任务：

- 添加任务时会弹出章节选择框，默认全选，可单章勾选、全选或清空，确认后只下载选中的章节。
- 卡片显示封面（优先取第 1 章 zip 的第一张图）、作品标题、作者、章节数、已完成章节数和总页数进度。
- 点「展开」显示章节列表；章节区域固定约两项高度，可在区域内部滚动。
- 点「收起」回到作品卡片。
- 展开后每个章节是独立任务：单独下载、单独打包、单独阅读，可分别重试/暂停/删除。

**多选模式**

点顶部「选择」或长按任务进入多选，顶部会变为：

| 按钮 | 功能 |
| --- | --- |
| 「取消」 | 退出多选并清空选择。 |
| 「全选」 | 选中当前 Tab 里的全部任务（不是全部任务）；再点一次清空。 |
| 「移动」 | 选择目标文件夹，把选中任务的 zip 复制过去并删除原文件；只处理已有 zip 的任务。 |
| 「删除」 | 批量删除，确认框同样区分「只删任务」和「连文件一起删」。 |

列表底部的批量按钮：

- 「下载中」Tab 底部：「全部暂停」「全部继续」。
- 「下载失败」Tab 底部：「全部清除」只删除失败任务记录，不删除 zip；「全部重试」重新排队当前列表里的失败任务。

### 4. 内置阅读器

在「已下载」Tab 点击任务卡片即可打开。首次打开会解压 zip，显示“解压中…”，之后会复用缓存。

| 操作/按钮 | 功能 |
| --- | --- |
| 轻点图片 | 显示/隐藏上下控制栏（默认隐藏，方便全屏阅读）。 |
| 顶部「关闭」 | 退出阅读器；也可以按系统返回键。 |
| 顶部标题 | 长按复制完整标题。 |
| 顶部页码 | 显示当前页 / 总页数。 |
| 「翻页」 | 左右滑动翻页（一次一页）。适合正常漫画分页。 |
| 「条漫」 | 上下连续滚动，适合长条图。切换模式时会保持当前页。 |
| 「首页」 | 跳到第 1 页。 |
| 「跳转」 | 输入页码后跳转，有效范围是 `1 - 总页数`；键盘完成键也可以直接跳。 |
| 缩略图条 | 点任意缩略图跳到对应页；当前页有主题色边框，并自动滚动到中间。 |
| 页码滑块 | 拖动后松手跳转；总页数为 1 时不显示。 |
| 长按图片 | 弹出「保存图片」，把当前页保存到系统相册；点遮罩取消。 |

- 阅读进度会在页面停稳后自动保存；再次打开会回到上次页码。
- 「翻页 / 条漫」的选择会记住，下次打开沿用。
- Android 9 及以下保存单页图片时会请求存储权限；Android 10+ 通过 MediaStore 保存。
- 如果 zip 已被移动/删除，或文件 URI 失效，阅读器会提示打开失败。

### 5. 搜索

搜索页顶部有两个模式：

| 模式 | 输入与结果 |
| --- | --- |
| 「标题·作者」 | 输入标题或作者关键词，回车或点搜索图标开始搜索；结果按页加载，底部「加载更多 (当前页/总页数)」继续。 |
| 「JM号」 | 只能输入纯数字；输入 `JM350234` 或带其他字符会提示“JM号必须为纯数字”。搜索成功时只显示这一本。 |

- 搜索结果会显示封面缩略图、标题、作者标签（最多 3 个，其余显示 `+N`）和页数；多章节作品会显示「多章节 · N章」，封面优先用接口返回值，缺失时自动拼接库的封面地址。
- 长按搜索结果的标题或作者标签可复制文字，并提示“已复制”。
- 点结果右下角「下载」后按钮会立即显示「加入中…」；单章节直接加入，多章节会先弹出章节选择框，确认后按钮变成「已加入」并禁用。
- 搜索请求返回、结果列表更新后搜索框才会自动清空；请求失败或无结果时保留输入。分页「加载更多」会复用上一次的搜索词，不需要重新输入。
- 如果该车号之前下载失败，按钮会显示「重试」，点击后重新排队下载。
- 长按结果，或点结果列表右上角的「选择」，可进入多选模式；支持全选并批量「加入下载」。
- 关键词搜索翻页时会保留之前的结果；切换搜索模式会清空结果。
- 搜索失败或没有结果时，页面会显示具体错误或“未找到结果”。

### 6. 设置

点右上角「设置」打开，各按钮功能如下：

| 设置项 | 功能 |
| --- | --- |
| 保存位置 | 显示当前目录。默认是 `系统下载 / JMComic`（Android 10+ 的 `Downloads/JMComic`）。 |
| 「自定义目录」/「更改目录」 | 打开系统文件夹选择器（SAF），授权后新任务保存到该目录；已有任务不受影响。 |
| 「恢复默认」 | 仅在自定义过目录时出现，清空自定义目录，回到系统下载目录。 |
| 「导入本地压缩包（ZIP）」 | 打开系统文件选择器，可多选 zip；按文件名识别 `JM<数字>`，没有 JM 号的用文件名作为 ID；成功导入为已完成任务，并复制到当前保存目录。重复车号或同名文件会跳过，结果用 Snackbar 汇总。导入完成后切到「已下载」Tab 查看。 |
| 同时下载任务数 | 下拉选择 `1 - 5`，默认 3；修改后立即写入设置，影响后续调度。 |
| 「自定义背景（颜色 / 图片）」 | 打开「主页背景」弹窗：「选择颜色」打开取色器，「选图片」进入可拖动/双指缩放的裁剪界面，按当前屏幕比例手动框选区域（不拉伸/压缩）；显示方式默认「填充屏幕（推荐）」，也可选「完整显示」。 |
| 「选择主题色」 | 打开颜色选择器，拖动色相/明暗后点「确定」应用，「取消」放弃；按钮、Tab、进度条、选中边框等会使用新主题色。 |
| 「规则说明」 | 在 App 内查看输入框和 Tab 的完整规则（与本文第 2、3 节一致）。 |
| 「查看日志」 | 查看当前日志快照；支持「清空」「复制」和「关闭」。反馈问题时可以先复制日志。 |
| 「关闭」 | 关闭设置弹窗。 |

> **Android 9 及以下注意**：系统下载目录无法直接写入时，必须先到「设置 → 保存位置 → 自定义目录」选择一个可写文件夹，否则下载完成时会提示“请先在顶部选择保存目录”。

### 7. 文件与数据

- 单章节本打包为 `JM{车号}-{标题}.zip`；多章节本的每一章单独打包为 `JM{车号}-{作品标题}-{章节标题}.zip`，章节标题为空时自动用“第N章”。
- 任务记录保存在 App 私有目录的 `tasks.json`，卸载 App 会丢失任务列表；已经保存的 zip 不会被卸载删除。
- 阅读器只会保留当前打开这一本的解压缓存，切换到另一本时会清理旧缓存。
- 封面缓存在 App 私有目录；删除任务不会自动删除封面缓存，但不会影响阅读。
- 作者信息随下载元数据写入 `tasks.json`；旧版本留下、尚无作者信息的已完成任务，在列表显示时会自动尝试补拉作者，失败也不影响阅读。
- 批量「移动」是“复制到目标目录 + 删除原文件”，目标目录已有同名文件时会自动生成不重复的文件名。

## 🧱 项目结构

```text
app/src/main/java/com/jmdl/
├── ui/        JmApp、SearchScreen、ViewerScreen、TaskRow、TaskGroupRow、Dialogs、UiStyle
├── data/      Task、TaskRepository、SettingsStore
├── download/  DownloadService、Storage、Zipper、Notifications
├── engine/    JmEngine（jmcomic 库封装）
├── core/      JmIdParser、FilenameSanitizer、PageOrdering
└── util/      AppLogger、CoverCache
```

## 🛠️ 构建

环境要求：

- JDK 17+
- Android SDK 35（`platforms;android-35`、`build-tools;35.0.0`）
- 使用项目自带 `gradlew.bat`，无需手动安装 Gradle

```bat
REM Debug
gradlew.bat :app:assembleDebug

REM Release（R8 + 资源压缩）
gradlew.bat :app:assembleRelease

REM 单元测试
gradlew.bat :app:testDebugUnitTest
```

也可以直接双击：

```text
build.bat        Debug + Release
一键打包.bat      Debug + Release，并打开输出目录
```

产物：

```text
app\build\outputs\apk\debug\app-debug.apk
app\build\outputs\apk\release\app-release.apk
```

> Release 默认开启 R8 和资源压缩。jmcomic 库已配置 keep 规则；如果特定设备出现异常，可以把 `app/build.gradle.kts` 里的 `isMinifyEnabled` / `isShrinkResources` 临时改为 `false` 排查。

### 签名

发布签名使用仓库内的：

```text
keystore/release.jks
signing.properties
```

密码等配置见 `signing.properties`。

## 🤖 GitHub Actions 自动发布 APK

工作流：`.github/workflows/android-release.yml`

- 推送到 `main`：构建 Release APK，上传为 Actions Artifact。
- 推送 `v*` 标签：自动创建 GitHub Release，并把 `JMComic-<tag>.apk` 挂到 Release 附件。
- Actions 页面也支持手动 `Run workflow`。

发布新版本：

```bat
git tag v1.0.1
git push origin v1.0.1
```

构建完成后打开：

```text
https://github.com/vvcxxc/jmDownload/releases/latest
```

## ❓ 常见问题

**安装提示“未知来源”？**  
在系统设置里允许当前浏览器/文件管理器安装未知应用。

**Android 9 及以下无法保存？**  
到设置里选择一个可写的保存目录；Android 10+ 默认使用 `Downloads/JMComic`。

**下载失败？**  
先在日志里看错误；网络域名不通时库会自动轮换域名，也可以稍后重试。部分本子可能因源站限制失败。

**导入的 zip 页序不对？**  
当前会按文件名自然排序，并跳过 `__MACOSX/._*` 垃圾文件。仍有问题可以在 Issue 里附上 zip 的文件名结构。

**为什么仓库里还有 QQ Bot 代码？**  
`main` 是 Android App；`qqbot` 分支保留原来的 QQ Bot 实现，两边独立。

**任务列表存在哪？**  
App 私有目录的 `tasks.json`；卸载 App 会清除。zip 本身在你选择的保存目录里。

## 🧰 技术栈

- Kotlin + Jetpack Compose + Material 3
- `minSdk 26`（Android 8.0），`compileSdk/targetSdk 35`
- [jmcomic-android-support](https://central.sonatype.com/artifact/io.github.jukomu/jmcomic-android-support)：JM 移动 API、图片下载与还原
- Coil：封面/阅读器图片加载
- Foreground Service：后台下载
- 无 Room：任务列表用 `org.json` 持久化，设置用 SharedPreferences
- R8 + resource shrinking

## ⭐ 支持项目

如果这个项目对你有帮助：

- 点一个 **Star**，这是最直接的支持。
- 把项目分享给需要的人：
  - [分享到 X / Twitter](https://twitter.com/intent/tweet?text=JM%20Downloader%20-%20JMComic%20downloader%20for%20Android&url=https%3A%2F%2Fgithub.com%2Fvvcxxc%2FjmDownload)
  - [分享到 Telegram](https://t.me/share/url?url=https%3A%2F%2Fgithub.com%2Fvvcxxc%2FjmDownload&text=JM%20Downloader%20-%20JMComic%20downloader%20for%20Android)
  - [分享到 Reddit](https://www.reddit.com/submit?url=https%3A%2F%2Fgithub.com%2Fvvcxxc%2FjmDownload&title=JM%20Downloader%20-%20Android%20JMComic%20downloader)
- 遇到问题请按 [Issue 模板](https://github.com/vvcxxc/jmDownload/issues/new/choose) 反馈，附上日志会更快定位。
- 想参与开发可以阅读 [CONTRIBUTING.md](CONTRIBUTING.md)，欢迎提交 PR。

[![Star History Chart](https://api.star-history.com/svg?repos=vvcxxc/jmDownload&type=Date)](https://star-history.com/#vvcxxc/jmDownload&Date)

## 🔎 相关关键词

禁漫天堂下载器、JMComic 下载器、18comic 下载器、JM 本子下载、Android 漫画下载器、多章节漫画下载、离线漫画阅读器、ZIP 打包、Kotlin、Jetpack Compose。

## ⚠️ 免责声明

本项目仅用于个人学习、备份和阅读已合法获取的内容。请遵守你所在地区的法律法规，不要传播侵权内容。使用本项目产生的任何后果由使用者自行承担。


