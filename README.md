# AndPy

Android 上的轻量 Python 编辑器 + 终端。**不依赖 proot**，APK 内置独立 CPython，
终端里可以直接使用 `sh`、`python`、`pip`，并可选连接 Termux 环境。

- 包名：`canner.andpy`
- 最低 Android：8.0（API 26），首期只打包 `arm64-v8a`
- 当前阶段：**可安装原型 + P0 稳定交付 / P1 编辑器体验**（编辑器 / 文件 / 运行 / 本地终端 / Termux 命令桥接）

## 已实现

- 内置 Python 3.14.11（CPython 官方 Android 嵌入包，裁剪版标准库）
- `python` / `python3` / `pip` / `pip3` 命令（应用内 PATH 可直接调用）
- 编辑器：CodeMirror 6 + Python 语法高亮（WebViewAssetLoader 本地加载）
- 编辑器手势：双指缩放字号（记住上次字号）、底部快捷符号栏（撤销/重做、Tab、缩进、括号、引号、=#+-*/&<>）
- 文件：应用私有工作区，支持新建、打开、保存
- 运行：保存当前文件后在终端执行 `python main.py`
- 本地终端：命令输入 + 实时输出，可停止进程（结束整棵进程树）
- Termux 模式：通过 `RUN_COMMAND` 把命令发给 Termux，命令结束后回传 stdout/stderr/退出码
- 内置 pip 已预装，默认使用清华 PyPI 镜像（可在 `assets/python/pip.conf` 修改）

## APK 里装了什么

| 内容 | 位置 |
|---|---|
| launcher `libandpy_python.so` | `jniLibs/arm64-v8a` |
| `libpython3.14.so`、ssl/crypto/sqlite 依赖 | `jniLibs/arm64-v8a` |
| 裁剪标准库、`lib-dynload`、pip、证书、pip.conf | `assets/python.zip` |
| 编辑器（CodeMirror 6 单包 + 符号栏） | `assets/editor` |

启动时把 `assets/python.zip` 解压到 `filesDir/python`，并在 `filesDir/bin` 创建指向
`nativeLibraryDir/libandpy_python.so` 的软链接。Android 10+ 不允许执行应用数据目录里的文件，
所以真正的可执行文件放在 APK 运行库目录中。

## 体积

- 运行时相关资产：APK 内约 15 MB（压缩后）
- 首次解压：约 35–45 MB（可用磁盘）
- 整个 APK 预计 25 MB 左右（arm64 单架构）

## 构建（推荐 GitHub Actions）

仓库自带 `.github/workflows/android.yml`：

1. push 到 `main` / `master`，或在 Actions 页面手动运行 `Build AndPy APK`。
2. 构建成功后，在对应运行页面的 **Artifacts** 下载 `AndPy-debug-apk`（zip，解压得到 `app-debug.apk`）。
3. 传到手机安装，允许“安装未知应用”。

本地构建（可选）：需要 JDK 17+、Android SDK 35、Gradle 8.7。
`aarch64` 主机上还要把 `android.aapt2FromMavenOverride` 指向 SDK 自带的 aarch64 aapt2
（见 `ANDROID-TOOLCHAIN.md`）。手机内存小，**不建议在本机跑完整 Gradle 构建**。

## 使用

- 编辑器顶栏：`文件` / `保存` / ▶ 运行。运行会保存文件并切到终端。
- 终端顶栏：`清空` / `说明`，下方切换 `内置` / `Termux` 模式。
- 本地终端示例：
  - `python main.py`
  - `pip install requests`
  - `ls -la`、`cat main.py`、`pwd`
  - `cd` 可在应用工作区内切换目录
- 运行 Python 时已设置 `PYTHONUNBUFFERED=1`，输出是实时的。

### pip 限制（重要）

Android 不是标准 PyPI 平台：

- ✅ 纯 Python 包（requests、flask、sqlite 相关纯 Python 包等）通常可装可用
- ⚠️ 带 C 扩展的包（numpy、pandas、cryptography 等）一般没有 Android wheel，`pip install` 会失败
- 需要这类包时，请使用 Termux 模式或预置专用 wheel；后续可以评估内置常用 C 扩展
- 不建议在应用内使用 `venv`（Android 上 `os.fork` 等能力受限）

### 连接 Termux（可选）

需要 Termux ≥ 0.109，并且：

1. Termux 中执行：
   ```sh
   mkdir -p ~/.termux
   echo 'allow-external-apps=true' >> ~/.termux/termux.properties
   termux-reload-settings
   ```
2. 系统设置 → 应用 → AndPy → 权限，授予“在 Termux 环境中运行命令”。
3. AndPy 终端切到 `Termux` 模式。

注意：Termux 模式是**命令级桥接**，输出在命令结束后一次性回传，不是流式；
vim/top 等交互式程序请直接在 Termux 里运行。Termux 可以用 `python`、`pip`、`pkg`。

## 项目结构

```
app/src/main/
  java/canner/andpy/
    MainActivity.kt        Compose 入口
    AndPyApp.kt            编辑器/终端界面与交互
    PythonRuntime.kt       解压运行时、环境变量、文件操作
    ShellUtil.kt           进程树清理、shell 引号
    TermuxBridge.kt        RUN_COMMAND 桥接与结果接收
  assets/editor/           CodeMirror 5 + Python mode
  assets/python.zip        裁剪标准库 + pip + 证书 + pip.conf（单包，避免逐文件提取漏目录）
  jniLibs/arm64-v8a/       launcher + libpython + ssl/crypto/sqlite
tools/launcher/            launcher C 源码与构建脚本
.github/workflows/android.yml
```

## 运行时来源

- Python 3.14.11 官方 Android 嵌入包（python.org）
- pip 26.3.1（PyPI）
- CodeMirror 6（`@codemirror/*`，MIT）；源码在 `tools/editor6/`
- launcher：`tools/launcher/andpy_python.c`，将官方 `libpython` 包装成 `python` 命令；
  argv[0] 以 `pip` 开头时自动执行 `-m pip`

## 真机测试记录

v0.1.0（2026-12-18 用户真机）：

- ✅ 内置 Python 3.14.11 可运行：`python main.py` 输出 `Hello from AndPy!`
- ✅ 内置终端、`sh`、`python` 命令正常
- ❌ `pip install` 报 `No module named 'pip._internal'`（已定位为运行时资源提取问题）
- ❌ 编辑器页面显示黑屏（CodeMirror 未加载）

v0.2.0 真机结果：

- ✅ pip 可正常安装 `requests`
- ✅ 编辑器右上角“运行”能正常执行
- ❌ 编辑器仍黑屏；红色错误面板一闪而过（根因：HTML 引用的 `mode/python/python.js`、
  `addon/edit/*.js` 路径和实际文件不一致，三个脚本 404）
- ❌ 终端输入带双引号的命令时报 `no closing quote`（中文输入法/自动纠错可能把直引号变成弯引号）

v0.3.0 修改：

- 修正 CodeMirror mode/addon 路径；CI 增加“HTML 引用的资源必须存在”的检查
- WebView 延迟到有真实尺寸后再加载；JS 用 `window.innerHeight` 以像素显式设置编辑器高度，
  避免 Compose 下 WebView 初始视口高度为 0 导致黑屏
- 真正错误会保留在错误面板；增加编辑器尺寸诊断
- 终端关闭自动纠错，并把弯引号/不间断空格规范化为 ASCII 后再执行
- **新增日志**：写入 `/sdcard/Android/data/canner.andpy/files/logs/`
  - `andpy.log`：启动、运行时解压、WebView/编辑器错误、尺寸诊断、终端命令与退出码
  - `terminal.log`：本地/Termux 终端输出记录
  - 每个文件超过 2MB 自动轮转为 `.1`

v0.3.0 真机结果：

- ✅ 编辑器能正常显示；`python main.py` 运行正常
- ✅ `pip install requests` 成功，`python -c` 验证通过
- ✅ 日志路径和日志内容正常
- 日志里发现启动时首个协程被取消、两个协程并发解压运行时的竞态（已在 main 修复）

v0.4.0（P1）修改：

- 编辑器从 CodeMirror 5 迁移到 **CodeMirror 6**：CM5 在 Android IME 上删除选中文本会触发
  `removeChild` 异常，导致删行失败、输入法退出；这是 CM5 的已知 Android 限制
- 新增 **双指缩放**：用触摸手势调整编辑器字号，范围 10–30px，记住上次字号
- 新增 **快捷符号栏**：撤销/重做、Tab、缩进、括号、引号、`= # + - * / & < >`；
  点符号不收起输入法，栏可横向滑动
- Python 语法高亮、括号匹配、自动闭合括号保持
- 修复启动解压竞态；CI 校验 HTML 引用的资源都存在
- 升级 `v0.4.0`（versionCode 4）

v0.4.0 真机验证通过：CodeMirror 6 修复了空行删行、删除选区时输入法退出和报错。
v0.4.1 精简符号栏为撤销/重做、Tab、缩进、`()[]{}`、引号、`= # + - * / & < >`。

v0.5.0（P0 稳定交付）：

- **固定发布签名**：CI 用 GitHub Actions Secrets 中的 keystore 构建 `release` APK，
  并校验签名证书 SHA-256 与 `ANDPY_CERT_SHA256` 一致；以后升级不必再卸载
  - 密钥备份在手机：`/sdcard/Download/DSH-Go/AndPy-signing-backup/`
  - GitHub Secrets：`ANDPY_KEYSTORE_BASE64`、`ANDPY_KEYSTORE_PASSWORD`、`ANDPY_KEY_ALIAS`、
    `ANDPY_CERT_SHA256`（不会进入仓库）
  - 从 v0.4.1（debug 签名）切到 v0.5.0（release 签名）仍需最后卸载一次；之后可覆盖升级
- **备份与导出**：
  - 文件对话框 → `备份工作区`：把当前工作区代码复制到
    `/sdcard/Android/data/canner.andpy/files/backups/workspace-<时间>/code/`
  - 编辑器右上角 ⋮ → `备份工作区` / `导出工作区`（zip 分享）
- **日志入口**：编辑器 ⋮ → `分享日志`（仅打包日志 zip，不含工作区代码）；终端顶栏 → `日志`
- **启动体验**：解压 Python 运行时期间显示进度提示文字
- **Termux 快捷入口**：编辑器 ⋮ → `在 Termux 中运行`
- CI 同时构建 debug / release，tag 触发的 Release 同时挂 release 和 debug APK

v0.5.1（编辑器光标修复）：

- 修复 Android/WebView 输入美化的 Python 词后按空格时，光标跳到词首的问题：
  编辑器加入 Android 光标保护逻辑（检测到“输入后被无操作地移回插入点之前”时还原光标），
  同时尊重点按/方向键等显式选择操作
- 诊断信息：日志里会出现 `[editor] diag: caret guard restored ...`

参考开源项目 **Acode**（同样是在 Android WebView + CodeMirror 6 中编辑代码）：它的 Android
`AppWebView` 默认启用 `NO_SUGGESTIONS_AGGRESSIVE` 键盘模式，在原生 `onCreateInputConnection`
中设置 `TYPE_TEXT_FLAG_NO_SUGGESTIONS | TYPE_TEXT_VARIATION_VISIBLE_PASSWORD`，
从源头上关闭输入法预测/自动纠错，避免预测文本与 WebView 光标互相干扰。

v0.5.2：

- 新增 `AndPyWebView`，在原生层禁用输入法联想/自动纠错（与 Acode 的默认键盘模式相同）
- 保留 v0.5.1 的 JS 光标保护逻辑，并扩展为同时处理“DOM 变更被 WebView 报告为替换”的情况

v0.5.3：

- 修复覆盖安装后 `nativeLibraryDir` 路径变化导致旧软链接悬空、`symlink EEXIST` 启动失败的问题：
  创建 `python`/`pip` 命令前无条件删除旧链接（`Files.deleteIfExists`）

v0.5.4（终端运行中输入）：

- 本地程序运行期间输入框保持可用：输入一行并点“发送”/键盘回车，会把这一行写入程序的 stdin
  （支持 `input()` 等交互式提示），不再必须点“停止”后才能输入
- Termux 模式运行中仍只提示等待（暂无流式 stdin 桥接）
- 运行中“停止”按钮保留；日志记录 `shell: stdin: ...`

v0.6.0（P1 高亮提示增强）：

- **自动补全**：基于 CodeMirror 6 autocomplete，纯本地无网络
  - 补全 Python 关键字/内置名（来自 `@codemirror/lang-python` 的 local/global completion）
  - 补全当前文件中出现过的变量、函数、类、导入名
  - 内置常用模块名（os、sys、math、json、time、random 等 25 个）
  - 代码片段：def、class、if、for、while、try/except、with、print()、input()
  - 输入时自动弹出候选，Enter/Tab 接受，Esc 关闭，候选面板深色样式适配
- **当前行与缩进提示**：
  - 当前行高亮加强（深蓝背景 + 左侧蓝色竖条）
  - 每行按 4 空格缩进层级绘制淡色缩进参考线（用 `ch` 单位，随字号缩放）
  - 行尾空格有淡色标记类 `andpy-trailing-space`

v0.6.1（补全/显示优化）：

- **Tab 接受补全**：候选面板打开时，键盘 Tab 或符号栏的 `Tab` 按钮接受第一项；没有候选时保留缩进插入
- **空格显示为半透明圆点**：使用 CodeMirror `highlightWhitespace`，空格显示淡色 `·`、Tab 显示箭头
  - 可在 `设置 → 显示 → 编辑器 → 显示空格符` 关闭，开关状态本地保存
- **缩进引导线**：左侧按每 4 空格缩进层级绘制淡蓝色竖线，空行会延续上下块的缩进；当前行高亮加强
- **补全词典改为配置文件**：应用启动/运行时把默认词典放在
  `/sdcard/Android/data/canner.andpy/files/config/completions.json`
  （已存在则不覆盖，直接读取用户修改版；损坏/缺失时回退到内置）
  - 配置结构：`modules`（模块说明）、`words`（常用类/词条）、`members`（模块/类成员函数）、`snippets`（代码片段）
  - 成员补全支持 `requests.ge`、`np.ar`、`pd.Da` 等（含别名 np/pd/plt/sns/px/go 和文件中 import 别名）
  - 词典规模：186 个模块、约 2970 个成员函数/属性、28 个词条、20 个代码片段
  - 覆盖标准库 + requests、numpy、pandas、flask、bs4、PIL、matplotlib（含 pyplot/axes/patches 等）、
    turtle、tkinter、pygame、cv2、openpyxl、docx、sqlalchemy、pydantic、fastapi、aiohttp、httpx、
    pytest、openai、torch、sklearn、scipy、seaborn、yaml、rich、pydub、moviepy、selenium、
    playwright、网络/数据库/绘图/机器学习等常用第三方库函数
- 设置入口：编辑器右上角 ⋮ → 设置（当前含 显示 → 编辑器 → 显示空格符，以及词典文件路径提示）
- 编辑器源码在 `tools/editor6/`，资源内构建产物为 `app/src/main/assets/editor/app.js`

v0.6.2（设置页与显示细化）：

- **空格圆点规则**：仅两个非空白字符之间的单个空格不显示圆点；行首缩进、行尾空格、连续
  2 个及以上空格显示更小的半透明圆点
- **缩进引导线持续显示**：不再只在有内容的行显示；空行会继承上下代码块的缩进，引导线在
  整个缩进块中保持连续（每 4 空格一级，最多 32 空格/级联样式）
- **独立设置页**：编辑器右上角 ⋮ → 设置，进入全屏页面（WebView 在底下保持不动，不丢编辑状态）
  - 设置首页（卡片）：`显示`、`代码补全`
  - `显示` → 卡片 `编辑器` → 开关 `显示空格符`
  - `代码补全` → 开关 `启用代码补全`；开启后可分别控制补全范围：
    `Python 标准库与关键字`、`第三方库`、`代码片段`、`文件中的名字`
  - 所有开关用 SharedPreferences 持久化，并即时下发给编辑器
- 设置页底部提示补全词典文件路径

v0.6.3（设置体验与符号栏增强）：

- **设置页切换动画**：进入/切换设置页时有 180ms 淡入 + 上滑小动画
- **设置页顶部路径**：显示如 `设置 > 显示 > 编辑器`；路径过长时横向滚动，不截断文字；
  非当前层可点击直接返回
- **自动换行选项**：`设置 → 显示 → 编辑器 → 自动换行`
  - 开启（默认）：超出屏幕宽度的文本自动折行
  - 关闭：不换行，横向滚动查看长行
  - 状态持久化并即时下发给编辑器
- **符号栏 `#` 智能注释**：
  - 未选中文本：光标处插入 `#`
  - 选中单行内的一段文本：只在选区第一个字符前插入 `#`
  - 选中多行：在每行行首（缩进之后）加 `#`；如果选中行已全部注释，则取消每行一个 `#`
  - 多行注释后选区保持映射，可再次点击 `#` 还原

v0.6.4（编辑体验修复）：

- **修复关闭自动折行时选中文本或点击定位光标导致编辑器横向跳动**
  - 关闭“自动折行”后，点击或选择文本保持当前横向滚动位置不变；仅当光标
    真正超出可见范围且正在输入时才做最小横向滚动
  - 纵向仍会随光标滚动
- **自动折行设置说明更新**：设置 → 显示 → 编辑器 → 自动折行
- **代码多时双指缩放更流畅**
  - 缩放过程中只更新 CSS 字号，不再每次移动都触发 CodeMirror 全量重新测量
  - 手势结束时才统一执行一次完整重绘，并保存字号
  - 限制中途 localStorage 写入频率
- **设置改为独立全屏页面 + 横向滑入动画**
  - 点击“设置”后从右侧平滑滑入，不再使用之前的淡入上移效果
  - 返回时向右滑出；进入子页面/返回上一级分别从右/左滑入
- **保留 v0.6.3 的修复**：编辑器与终端同时保留在界面中，快速切换不再丢失终端内容或出现 `AndPyEditor is not defined`

v0.6.5（双指缩放优化）：

- **双指缩放改用 GPU 缩放预览**：缩放过程中只对编辑器做平滑的 CSS scale 变换，
  不再在每一帧改动字号/行高，因此代码量大时也流畅
- 缩放结束时才提交新的字号、保存设置并执行一次 CodeMirror 重新测量
- **修复行号重叠**：行号区跟随同一字号与行高，缩放过程中和结束后不会再重叠
- 保留 v0.6.4 的关闭自动折行选中不跳动、设置页横向滑入动画等改动

v0.6.6（文件树与外部目录）：

- **文件树**：编辑器右上角“文件”改为树状视图
  - 工作区支持展开/折叠子目录，点击文件直接打开，当前文件有 `●` 标记
  - 新建文件仍在工作区根目录（外部目录下暂不支持新建）
- **打开外部目录**：
  - 点击“打开外部目录…”通过系统文件夹选择器（SAF）授权任意目录
  - 记住上次选择的目录，可在“工作区 / 外部目录 / 更换…”之间切换
  - 外部目录同样以文件树展示，可打开、编辑、保存外部 `.py` 等文本文件
  - 标题栏会显示“· 外部”标记
  - 运行外部文件时，会先把当前内容复制到工作区内部临时目录 `.andpy_external/` 再执行
    （因为内置 Python 进程无法直接读取 SAF content URI；外部目录内的相对 import 暂不支持）
  - 外部目录权限使用持久化 URI 权限，重启应用后仍可使用
- 外部目录需由系统文件管理器授权；不同 Android 版本的文件夹选择器位置略有不同

v0.6.7（文件抽屉、多文件标签、自动保存）：

- **文件树改为左上角抽屉**
  - 顶栏左上角三横杠图标，点击后文件树从左侧滑出（覆盖编辑器，不挤压 WebView）
  - 抽屉顶部显示当前根目录、当前文件的绝对路径（外部目录映射为可读路径）
  - 支持“打开外部文件…”（单文件 SAF 选择器）和“打开外部目录…”（目录树）
  - 点击文件打开并关闭抽屉，点击目录展开/折叠
- **多文件标签**
  - 编辑器上方增加文件标签栏，可同时打开多个文件（工作区与外部文件均可）
  - 点击标签快速切换（切换前自动保存当前文件），标签可关闭
  - 外部文件打开后标题栏仍标记“· 外部”
- **定时自动保存**
  - 每 30 秒自动保存当前活动文件（仅编辑器内容已加载完成时，避免切换过程中写错文件）
- 保留之前的文件树/外部目录/选中不跳动/流畅缩放等功能

## 已知问题 / 下一步

- v0.6.7 的文件抽屉、多标签切换、外部文件选择与自动保存需要真机确认
- 终端目前是“命令输入 + 实时输出”，不是完整 PTY；如需 vim/top 交互可后续加 PTY
- 文件管理暂只支持应用工作区；后续加文件树、多标签、SAF 导入/导出（P2）
- 首次启动解压标准库需几秒，可后续优化为 zipimport/预编译
- Termux 结果回传依赖 Termux ≥ 0.109；尚未在真机验证
