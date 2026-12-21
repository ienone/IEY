# IEY 界面约定

- 禁止用中点「·」作为界面文案的分隔符。不同含义的信息用布局间距、分行或语义明确的短句区分。保留歌曲名、艺人名和用户原文里的原有标点。
- 页面顶部栏与正文之间不加横向分隔线。聊天页的头像、昵称和返回按钮所在的顶部栏下方同样禁止加线。使用留白和背景层次区分区域。

## 自主迭代

- 用户委托自主迭代时，沿实际使用路径发现问题，按体验影响自主排序、实施和验证。允许大幅重构，无需逐项确认。用户指定范围或仅要求审计时，以该次范围为准。
- 按 Material 3 Expressive 设计，优先使用官方组件。分别检查桌面键鼠和移动触控体验，验证转场中断和减少动效模式。
- 改变产品定位、移除重要功能、执行不可逆数据迁移、引入费用或新隐私风险、推送或发布前，须获得明确授权。

## 版本与安装包命名

- 产品版本遵循 SemVer。正式版用 `0.1.0`，Git 标签用 `v0.1.0`。测试版按 `0.1.1-alpha.1`、`0.1.1-alpha.2` 递增，也可使用 `beta.N`、`rc.N`。同一批跨端安装包共用产品版本。
- 本地试包从仓库根目录运行 `./scripts/package-trial.sh`。单端构建使用 `--macos`、`--linux`、`--windows` 或 `--android`，桌面包在对应系统上构建。先用 `--version-only` 核对下一版本。若 `dist/` 已清理，核对已安装和已交付的产品版本，必要时更新 `version.properties` 的 `ieyDevelopmentVersion`，避免重用序号。
- 本地测试包放在 `dist/`，文件名如 `IEY-0.1.1-alpha.2-macOS-arm64.dmg`、`IEY-0.1.1-alpha.2-Android-arm64-release.apk`。正式发布包按 `.github/workflows/release.yml` 命名，如 `IEY-v0.1.0-macOS-arm64.dmg`。
- `1.1.x` 仅用于原生安装器的升级编号。交付文件名、应用「关于」和对用户报告的版本均使用产品版本。交付前按平台核对包内产品版本与文件名。macOS 查 `IEYProductVersion`，Windows 查 `IEY.exe` 的 `ProductVersion`，Linux 查 deb 的 `Version`（预发布分隔符为 `~`），Android 查 `versionName`。
