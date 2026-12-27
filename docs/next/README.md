# CueLens 下一轮任务计划

**先保证首次演示能稳定导出，再改善上手体验。** 首轮从 N01、N05、N06 开始。还有并行资源时分给 N02、N03、N04。N08 先完成脚本，N07 验收后再锁定视频和材料。

当前源码为 v0.23.0 / 32，Android 目录的 Git 树为 `e93e85ffa6a157cbc7e7096810032aa141ce03ca`。本地集成提交为 `a5722a39f3563d3acfce6385066232f3c7eee0d7`（work/cuelens-r-int）。GitHub main 保留原有仓库历史，提交号不同。请以 Android 目录树核对两份源码。

已集成 R11 补充素材隐私核对、R12 只换画面、R13 成片诊断、R14 现场质量提示、R15 相册和导出界面、R17 创作足迹、R18 首次演示、R19 性能优化。R10 首页待接入，R16 视觉检索仍为独立实验。Room 19，工程包格式 1。

本轮重新执行 153 个类、1869 项 JVM 测试及 Debug 构建，全部通过。导出工具的 17 个可移植用例和 3 项守卫检查符合预期。7 个历史用例依赖本地媒体，本轮未跑。设备与成片数据引用已有集成报告，仍有帧缺口、人工核对和真机证据待补。

## 如何分发

给每个对话发送下面的单张任务卡即可。卡内有起点、修改范围、验收和交付要求。工期按单人估算，设备和参与者等待另计。P0 表示影响演示可靠性或验收，P1 表示提升体验或展示效果。

| 任务卡 | 优先级、启动时机和预估 | 交付目标 |
| --- | --- | --- |
| [N01 修复首次演示导出的帧缺口](N01.md) | P0 · 立即开始 · 预计 1–2 天 | 让评委全新安装后走默认流程，直接导出时长正确、无异常停帧的示例片。 |
| [N02 把 R10 首页接回当前版本](N02.md) | P1 · 可并行 · 预计 0.5–1 天 | 让新用户知道如何体验，老用户能够回到刚才的剪辑位置，保留 R18 首次演示与 R15 视觉规范。 |
| [N03 缩短首次体验的等待时间](N03.md) | P1 · 现在测基线，待 N01 后复测 · 预计 1 天 | 让用户更早看到可操作的界面，等候期间能退出并在下次继续。 |
| [N04 补齐相册与导出页的可访问性](N04.md) | P1 · 可并行 · 预计 0.5–1 天 | 让小屏、放大字体和读屏用户能独立完成选素材、查看导出状态、处理失败。 |
| [N05 验证只换画面、保留原声与隐私核对](N05.md) | P0 · 现在建用例，N01 后做最终回归 · 预计 1 天 | 给导出后的成片建立可复核证据，证明画面、声音、隐私提示和工程状态与用户选择一致。 |
| [N06 完成真机与首次使用观察](N06.md) | P0 · 立即准备设备和脚本，候选确定后复测 · 预计 1–2 天 | 检验拍摄、导出、文件选择和失败恢复在真实设备上是否可用，并明确用户最容易卡在哪一步。 |
| [N07 统一集成、回归与候选冻结](N07.md) | P0 · N01–N06 有交付后开始 · 预计 0.5–1 天 | 确定一个可复现、可回退的比赛候选版本，避免各对话在不同代码和安装包上得出互相矛盾的结论。 |
| [N08 整理匿名参赛材料与 90 秒演示](N08.md) | P1 · 可先写脚本，等待 N07 后定稿 · 预计 1 天 | 把评委能看到的任务、产品决策和最终效果连成一条可验证的演示。 |

## 合作顺序

1. 第一天并行做 N01 复现与源片对照、N05 用例、N06 设备和招募。N02 独占首页和 MainActivity，N03 独占首次演示状态与弹层，N04 只碰相册和导出局部界面。N08 建立素材缺项表。
2. 第二到三天用 N01 修复后的示例做 N03 性能复测与 N05 对照回放。N02 和 N03 联调一次新装、跳过和重进。N06 用同一候选重走真机流程。有限资源下优先保证一条全新安装到回放的连续记录。
3. 第四天起由 N07 按提交逐项合入，确定唯一候选，再由 N08 按实测内容录制。未达到条件就列出问题，不按日期强行宣布通过。当前 S06 r2 冻结包不变。

## 在独立目录开工

本地多工作树仓库可在仓库根执行下面三行，任务编号换成自己的，并先用 `git worktree list` 确认名称未占用。若已有人接手同一编号，请另取后缀。

```powershell
git worktree add -b work/cuelens-n01 .worktrees/cuelens-n01 a5722a39f3563d3acfce6385066232f3c7eee0d7
Set-Location .worktrees/cuelens-n01
git rev-parse HEAD:android
```

GitHub 新克隆使用以下方式。若 main 已向前推进，先检查差异与已交付的任务，再确定基线，保留他人变更。

```powershell
git clone https://github.com/MOKO-TB/CueLens.git CueLens-N01
Set-Location CueLens-N01
git switch -c work/cuelens-n01
git rev-parse HEAD:android
```

## 验证与交接

使用 JDK 21 和 Android SDK 35。在 `android` 目录运行 `.\gradlew.bat --max-workers=2 :app:testDebugUnitTest :app:assembleDebug`。本地已有全部缓存时才添加 `--offline`。在 macOS 或 Linux 使用 `sh gradlew`。需要比对导出时，从根目录按 [S02 使用说明](https://github.com/MOKO-TB/CueLens/tree/main/tools/export_qa) 配置 Python 3.10+、ffmpeg 和 ffprobe。

只跑随仓库分发的 17 个用例可在仓库根执行下列 PowerShell 命令。退出成功代表判定符合预期，包含应当失败的负例。

```powershell
$cases = Join-Path $env:TEMP ([guid]::NewGuid().ToString())
New-Item -ItemType Directory -Path $cases | Out-Null
Get-ChildItem tools/export_qa/cases -Filter '*.case.json' | Where-Object { $_.Name -notlike 'hist_*' } | Copy-Item -Destination $cases
python -B tools/export_qa/selftest.py --cases-dir $cases --out-dir deliverables/S02/portable
```

### 每个对话交回以下内容

- 任务编号、基线、分支、提交号、需要合入的文件与依赖任务。
- 修复前后差异、复现步骤、实测设备、执行命令、通过数、失败数和未测项。
- 匿名证据路径、仍有风险、回退提交、是否建议纳入候选及理由。
- 分开记录自动化结果、人工判断和建议指标。仅将可公开的代码和匿名文档提交到各自分支。原始录屏、密钥、数据库和用户素材留在本地。
