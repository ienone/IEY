# IEY 前端架构与 Material 3 Expressive 设计规划（已拍板定稿）

> **目标平台**：Android、macOS、Windows（Compose Multiplatform）  
> **视觉定位**：纯粹、克制、富有艺术张力的 **Material 3 Expressive（M3E）**，引入**椒盐音乐（Salt Player）风格的日夜双态多色流光背景**、无缝共享元素与物理弹簧动效，并从架构第一天起完整支持**预测性返回手势（Predictive Back）**。

---

## 一、已拍板核心决策

1. **主导航**随窗口宽度调整。窄屏底栏设首页、发现、曲库和设置。桌面侧栏可展开和收起，主内容上方依次放置返回、前进和搜索。侧栏宽度变化时，顶栏和内容区同步移动。
2. **全局配色由用户选择**。设置提供十组基础色，浅色、深色和跟随系统通过播放器缩略图预览。高对比度深色主题默认关闭，开启后仅在深色模式使用纯黑底色和 Material 的 0.5 对比度。播放页跟随应用明暗。重启后恢复所选配色和模式。
   - 首页、导航、搜索、音乐库等页面使用全局配色。悬停曲目时只改变这一行的底色，移开后恢复。
   - 歌手页从照片取色。头图底色向曲目区渐隐，简介链接、描边和分区指示跟随照片，主播放按钮使用照片配色中的 tertiary 和 onTertiary。专辑和歌单的封面配色延续到页内列表与操作。
   - 播放栏、展开舞台、队列、当前歌词和各列表的当前曲目共享播放配色。切歌时只更新这些位置，浏览页与导航保持稳定。暂停时保留曲目强调色，播放指示停止运动。
   - 在「外观与动效」可对比并选择十种 MaterialKolor 配色风格。默认 SchemeCmf，选择同时作用于基础主题、图片区域、播放和悬浮窗。图片缩采样到 32 × 32，使用 Celebi 聚类和 Score 排序，最多保留三色。前一至两色直接交给 CMF，第二色影响 tertiary。无需判断图片属于几个色系。其他风格用第一色生成各自的色盘。切换风格复用已提取的颜色。
   - 流光保留四角混色动画。默认主色、tertiary 和中性色取自 CMF 色盘，第三个图片色只参与流光。没有第三色时使用主色盘的另一档明度。其他风格使用各自的 secondary 色盘作为第三色。深浅模式分别选取背景明度，歌词和控制按钮使用对应的 Material 角色。
   - 新组件按所在页面读取 MaterialTheme。只在表示当前播放时读取 playbackScheme，常规选择、悬停与错误状态各用自己的颜色。配色回归见 ColorRolesTest 和 VisualAcceptanceTest。
   - 动态背景默认设为「仅播放器」，覆盖展开的播放界面和桌面固定的歌词、队列侧栏。收起的播放条跟随歌曲配色。选「整个应用」时，浏览页面的背景使用全局配色。选「关闭」时，播放器也沿用全局配色。
   - 歌词设置和播放器显示设置共用预览，可查看本曲或示例歌词，随对齐、字号、译文和音译设置更新。设置页沿用歌曲列表的圆角分组。组名放在容器外，同组各行共用外轮廓，行间用通栏细缝分隔。音量和静音通过底部播放栏或展开播放器的扬声器按钮调整。
3. **桌面端播放栏**：采用纯粹 M3E 风格的**底部居中悬浮圆角播放坞（`FloatingPlayerDock`）**，两侧留白，绝不拉伸成厚重通栏。
4. **反“桌面膨胀”密度控制**：建立 `IeyDensityTokens`，桌面端（Expanded）严格收紧列表行高（`52–56dp`）、字号比例与最大内容区宽，避免平板 UI 硬放大的割裂感。

---

## 二、四层空间层级架构（Spatial Layer Architecture）

全局统一包裹在单个 `SharedTransitionLayout` 下，保证跨层元素连续形变：

- **Layer 0 — 动态流光画布（Ambient Flow Canvas）**：
  - 全屏底层渲染 4 色有机流动渐变（Desktop JVM 用 Skiko `RuntimeEffect` / SkSL，Android API 33+ 用 AGSL `RuntimeShader`，低版本降级为多层动画 `Brush.radialGradient`）。
  - 播放舞台切歌时，封面色经 `MotionScheme.expressive().slowEffectsSpec()` 平滑晕染；暂停播放时流动速度平滑衰减。
- **Layer 1 — 自适应导航壳 + 内容路由栈（Navigation 3）**：
  - **Compact (`< 600dp`，Android 手机竖屏)**：Edge-to-Edge 悬浮紧凑 4-Tab 底栏 + 上方悬浮圆角 `MiniPlayer` 胶囊。
  - **Medium (`600–840dp`，折叠屏/窄窗)**：左侧可展开 `WideNavigationRail`（4 Tab）+ 底部居中悬浮 `FloatingPlayerDock`。
  - **Expanded (`>= 840dp`，macOS/Windows 桌面)**：左侧可展开 `WideNavigationRail`（4 Tab + 歌单快捷锚点）+ 主内容区（支持 List-Detail 双栏）+ 底部居中悬浮 `FloatingPlayerDock`。
  - **路由栈**：首页、发现、曲库和设置是窄屏一级页面。搜索、歌单、专辑、歌手主页和每日推荐使用各自的路由，登录使用弹窗。
- **Layer 2 — 沉浸式播放舞台（Now Playing Stage）**：
  - 与 `MiniPlayer` / `FloatingPlayerDock` 共享同一个 `expansionProgress: Float (0f..1f)` 状态源，绝不作为独立普通路由页。
  - 支持点击展开、纵向拖拽展开/收回、以及系统预测性返回手势实时驱动坍缩。
  - 移动端：封面主舞台 ↔ 逐字歌词舞台（YRC 弹簧惯性滚动）无缝切换；桌面端：左侧呼吸感封面 + `WavyProgressIndicator` 波形进度条 + 形变主播控，右侧大字号逐字歌词 / 待播队列无缝切换。
- **Layer 3 — 瞬态浮层（Transient Overlays）**：
  - 待播队列抽屉 / 侧滑面板、音质切换与歌曲操作 `FloatingToolbar` / BottomSheet、全局 Snackbar（自动避让播放栏）。

---

## 三、纯粹 M3E 视觉与无缝动效规范

- **主题底座**：`MaterialExpressiveTheme` + `MotionScheme.expressive()`。
- **物理弹簧优先**：所有空间位移、展开、缩放一律绑定 `MotionScheme` 的 `fastSpatialSpec` / `defaultSpatialSpec` / `slowSpatialSpec`；色彩与透明度绑定 `effectsSpec`（严禁过冲）。
- **语义化图形形变（`MaterialShapes`）**：
  - 主播放/暂停按钮：静止态圆角矩形/Squircle ↔ 播放态弹簧形变为多瓣柔和星形/波浪圆（`SoftBurst` / `Cookie12Sided`），伴随极缓慢旋转。
  - 进度条：采用 M3E **`WavyProgressIndicator`**（播放时流动正弦波，暂停时平滑拉直，并显性标注试听区间与实际音质 Badge）。
  - 加载态：采用 M3E **`LoadingIndicator`** 多边形连续形变。
  - 分面筛选：采用 M3E **`ConnectedButtonGroup`**（选中项圆角膨胀，邻近项弹簧挤压）。
- **四条核心无缝过渡**：
  1. `MiniPlayer` / `FloatingPlayerDock` ↔ `NowPlayingStage`（连续手势 + `sharedElement`）
  2. 歌单/专辑卡片 ↔ 详情页（`sharedBounds` Container Transform）
  3. 搜索胶囊 ↔ 展开搜索覆盖层
  4. 切歌时封面横向跟手滑切 + 4 色流光缓慢晕染 + 歌词弹簧归位

---

## 四、Day-1 预测性返回手势（Predictive Back）架构契约

采用 CMP 官方 **`NavigationBackHandler`**（`navigationevent-compose`）与 **Navigation 3 (`NavDisplay`)**，严禁使用已废弃的 `PredictiveBackHandler`。

### 严格分层返回仲裁优先级（从高到低）
1. **Layer 3 瞬态浮层**：队列/菜单/搜索激活时优先消费返回，侧滑进度 `progress (0f..1f)` 实时驱动位移/缩放，取消则弹簧复原。
2. **Layer 2 沉浸式播放舞台**：展开态拦截返回，侧滑进度实时缩小舞台、增大圆角、微偏并透出 Layer 1；释放越过阈值后衔接 `SharedTransition` 坍缩回 MiniPlayer/Dock；取消则弹簧回弹回全屏。
3. **Layer 1 详情路由栈**：`depth > 1` 时由 `NavDisplay` 的 `predictivePopTransitionSpec` 消费（顶页缩放 ~0.9x + 圆角增大 + 位移，底页视差浮现）。
4. **Layer 1 根页面**：处于根页面时 `isBackEnabled = false`，直接交还 Android 系统执行原生 Back-to-Home 预测性动画，绝不阻断。

---

## 五、并行开发目录边界与视觉审校验收标准

| 轨道 | 独占目录 | 职责 |
| --- | --- | --- |
| **Session A（Rust Core）** | `rust/` | `ncm-api-rs`（`582f7b7`）适配层、账号会话隔离、强类型业务模型（歌曲/歌单/逐字歌词/音源有效期与试听区间）、单测与匿名烟测 |
| **Session B（CMP M3E 前端）** | `app/` | CMP 桌面+Android 工程、`MaterialExpressiveTheme` + 椒盐风日夜双态流光 Shader、四层空间壳、4-Tab 自适应导航、`NowPlayingStage`、预测性返回仲裁、Mock 数据与三断点截图/动效关键帧验收 |

### 视觉与动效审校硬标准
- **三断点截图**：`Compact (390×844)`、`Medium (840×900)`、`Expanded (1440×900)`，覆盖**日间 + 夜间**双模式与 4 个 Tab + 歌单详情 + Now Playing 展开态。
- **动效与预测性返回关键帧拼接图（Contact Sheet）**：至少输出 `NowPlaying 展开 (0% / 25% / 50% / 75% / 100%)` 与 `Predictive Back 返回进度 (0% / 35% / 70% / 100%)` 的关键帧图，供架构师目视审校。
