# 图像增强显示模式实现与移植指南

## 1. 范围与实现依据

本文供其它项目复用 SDK 或自行实现同等显示功能，覆盖模式定义、像素算法、相机接入、参数切换和验收。

基线为本仓库 `EnhanceActivity`、`EnhanceModeCatalog`，以及 Enhance 0.4.11 / Core 0.4.13 AAR。仓库未提供 SDK Java/C++ 源码；SDK 接口、GPU 分支和公式已通过本地 `classes.jar` 字节码及内嵌 GLSL 常量核对。本文不推断 native CPU 路径与 GPU 逐像素一致；历史代码中的设备验证记录也不是本次实测。

Enhance AAR SHA-256：

```text
789af43cf19c8bdead86e59b4a2064d39f38964205259be2c9d40d9c04b25b23
```

随文提供该版本内嵌 Shader 原文，可用于准确复现：

- [顶点 Shader：enhance.vert](enhance-display-shaders/enhance.vert)
- [片元 Shader：enhance.frag](enhance-display-shaders/enhance.frag)

这两个文件是实现参考，不加入 App 构建；当前 App 仍使用 AAR 内实现。

## 2. 显示模式与配色表

模式常量位于 `com.rzxz.eyealgo.ProcessOptions`。`XXX_ON_YYY` 表示前景 XXX、背景 YYY；中文名称按“背景底、前景字”描述。RGB 使用 0～1。

| ID | 常量（省略 MODE_） | 名称 | 背景 RGB | 前景 RGB |
| --- | --- | --- | --- | --- |
| 0 | FULL_COLOR | 全彩 | 保留图像颜色 | 保留图像颜色 |
| 1 | GRAYSCALE | 灰度（诊断） | 连续灰阶 | 连续灰阶 |
| 2 | WHITE_ON_BLACK | 黑底白字 | 0,0,0 | 1,1,1 |
| 3 | BLACK_ON_WHITE | 白底黑字 | 1,1,1 | 0,0,0 |
| 4 | GREEN_ON_BLACK | 黑底绿字 | 0,0,0 | 0,1,0 |
| 5 | BLACK_ON_GREEN | 绿底黑字 | 0,1,0 | 0,0,0 |
| 6 | YELLOW_ON_BLACK | 黑底黄字 | 0,0,0 | 1,1,0 |
| 7 | BLACK_ON_YELLOW | 黄底黑字 | 1,1,0 | 0,0,0 |
| 8 | RED_ON_BLUE | 蓝底红字 | 0,0,1 | 1,0,0 |
| 9 | BLUE_ON_RED | 红底蓝字 | 1,0,0 | 0,0,1 |
| 10 | WHITE_ON_BLUE | 蓝底白字 | 0,0,1 | 1,1,1 |
| 11 | BLUE_ON_WHITE | 白底蓝字 | 1,1,1 | 0,0,1 |
| 12 | YELLOW_ON_BLUE | 蓝底黄字 | 0,0,1 | 1,1,0 |
| 13 | BLUE_ON_YELLOW | 黄底蓝字 | 1,1,0 | 0,0,1 |
| 14 | GREEN_FILTER | 绿色滤色 | 连续绿色调 | 连续绿色调 |

共 15 项：14 种客户模式加灰度诊断。`isReadingMode()` 仅对 2～13 返回 true；绿色滤色不是双色文字分割。

`EnhanceModeCatalog` 提供 `labels/valueAt/indexOf/labelFor`，统一服务 UI、业务和测试。其它项目也应维护单一目录，不依赖 UI 下标永久等于 SDK ID。外部输入先调用 `ProcessOptions.isSupportedMode(mode)`；构造器只保存字段，不负责校验。

## 3. 显示架构与对比布局

```mermaid
flowchart LR
    UI[界面或语音] --> Options[ProcessOptions 快照]
    Camera[Camera2 repeating request] --> Surface[SDK Surface / SurfaceTexture]
    Surface --> OES[外部 OES 纹理]
    OES --> GL[GpuEnhanceView GL 线程]
    Options --> GL
    GL --> Raw[左：原图]
    GL --> Enhanced[右：增强]
```

当前主链路为 Camera2 → SDK OES 输入 Surface → GPU 显示，避免逐帧 Java YUV 拷贝和 Bitmap 转换。这里“零拷贝”指避免应用层这些拷贝，不保证驱动内部没有拷贝。

`setCompareEnabled(true)` 在一个 View 内绘制两张完整画面：左侧 `uApplyEffects=0`，右侧为 1；不是把同一画面左右各裁掉一半。设 false 则全区域单面板显示增强图。

每个面板独立按源图比例居中适配，剩余区域清黑。设面板为 `Pw×Ph`、源图为 `Sw×Sh`，缩放系数为 `min(Pw/Sw,Ph/Sh)`，显示宽高取整并居中。不要直接拉伸填满。

## 4. Android 项目复用 SDK

### 4.1 环境和依赖

当前 Demo：Java 11、minSdk 24、compileSdk 30、ARM64、Gradle 7.5.1 / AGP 7.4.2。可先按此基线验证，再升级构建环境。

```groovy
dependencies {
    implementation files("libs/eye-algo-core-0.4.13-release.aar")
    implementation files("libs/eye-algo-enhance-0.4.11-release.aar")
}
```

第三方依赖按实际引用补齐，Demo 从 `SDK/Dependencies` 加载。Core/Enhance 成套管理；若沿用模型资源校验脚本，应保留匹配资产及校验策略。Manifest 声明 CAMERA，并申请运行时权限；单独增强预览无需复制其它业务的录音权限。

### 4.2 创建 View 和切换模式

下面是 Activity 内的关键片段；权限、相机打开及会话按下一节连接。采用不可变参数和原子引用，避免多个独立字段更新时读取混合状态。需导入 `AtomicReference`、`ProcessOptions`、`GpuEnhanceView` 及对应 Android 类型。

```java
private final AtomicReference<ProcessOptions> options =
        new AtomicReference<>(ProcessOptions.defaults());
private GpuEnhanceView enhanceView;

private void createEnhanceView(ViewGroup container) {
    enhanceView = new GpuEnhanceView(this);
    container.addView(enhanceView, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT));
    enhanceView.setCompareEnabled(true);
    enhanceView.setProcessOptionsProvider(options::get);
    enhanceView.setInputSurfaceListener((surface, texture) -> {
        // 在权限、生命周期允许时启动 Camera2；
        // 将 surface 同时作为会话输出和 CaptureRequest target。
    });
    enhanceView.setErrorListener((stage, message) ->
            Log.e("Enhance", stage + ": " + message));
}

private void selectMode(int mode) {
    if (!ProcessOptions.isSupportedMode(mode)) {
        throw new IllegalArgumentException("Unsupported mode: " + mode);
    }
    ProcessOptions old = options.get();
    options.set(new ProcessOptions(
            mode, old.brightness(), old.contrast(), old.saturation(),
            old.sharpen(), old.edgeEnhance(), old.zoom(), old.blueFilter(),
            old.denoise(), old.readingThreshold(), old.strokeFill(),
            old.edgeThreshold()));
    enhanceView.requestRender();
}
```

所有状态写入建议由 UI 线程统一执行；GL 线程只读取快照。Provider 每次绘制时调用，必须快速返回，不访问磁盘或执行阻塞操作。

Provider 的优先级高于 `setProcessOptions()`，两种方式选一种。使用 Provider 时更新其返回状态；不使用时直接 `setProcessOptions(options)`，后者内部请求重绘。

Demo 用 volatile 字段和 `currentOptions()` 每帧构建参数。下拉框通常等下一相机帧生效，自动化入口会显式请求重绘；移植项目建议所有参数变化后 `requestRender()`，使静止画面也更新。

### 4.3 Camera2 接入顺序

1. 等待输入 Surface listener 或 `isInputSurfaceReady()`。GL 上下文重建后重新获取 Surface，不永久缓存旧对象。
2. 查询 `SCALER_STREAM_CONFIGURATION_MAP.getOutputSizes(SurfaceTexture.class)`。Demo 首选 1280×720；否则选不超过目标宽高的最大面积，仍无候选则选最小面积。
3. 调用 `enhanceView.setSourceSize(width,height)`，并对 `inputSurfaceTexture()` 调用 `setDefaultBufferSize(width,height)`。
4. 将 `enhanceView.inputSurface()` 加入 Camera2 会话输出，同时 `request.addTarget(surface)`。
5. 调用 `session.setRepeatingRequest()` 持续送帧。此主链路不需要 ImageReader，也不需要再初始化 EyeEnhanceSdk 重复处理。
6. USB 相机优先选择 `LENS_FACING_EXTERNAL`；Demo 仅在只有一个 Camera2 设备时允许未标记 external 的回退。多个设备应明确选择；HAL 没暴露 USB 相机时需要 UVC 适配。

AWB 和曝光补偿设置在 Camera2 请求上，发生在 Shader 前；须查询设备能力。软件 brightness 与相机曝光是不同控制。

### 4.4 生命周期与线程

- `onResume()` 调用 View 的 `onResume()`，输入 Surface 就绪后恢复相机。
- `onPause()` 先停止 repeating request，关闭 session/camera，再调用 View 的 `onPause()`。
- `onDestroy()` 停止业务线程并调用 `release()`。输入 Surface 由 View 管理，不提前释放正在使用的对象。
- SDK 使用 OpenGL ES 2.0 按需绘制；帧回调触发渲染，多次回调可以合并，不应堆积预览队列。
- `updateTexImage()` 和 GLES 调用在 GL 线程。输入就绪、统计、错误回调通过 View 投递；参数 Provider 在 GL 绘制中读取。

## 5. 参数契约与模式差异

完整构造器顺序如下；特别注意 denoise 在 blueFilter 后：

```java
new ProcessOptions(mode, brightness, contrast, saturation,
        sharpen, edgeEnhance, zoom, blueFilter, denoise,
        readingThreshold, strokeFill, edgeThreshold);
```

| 参数 | 默认 | UI 范围或 GPU 限制 | 作用 |
| --- | --- | --- | --- |
| brightness | 0 | UI −1～1 | 连续颜色亮度偏移 |
| contrast | 1 | UI 0～3 | 以 0.5 为中心调对比度 |
| saturation | 1 | UI 0～3 | 连续颜色饱和度 |
| sharpen | 0 | GPU 0～2 | 邻域反差锐化 |
| edgeEnhance | 0 | GPU 0～2 | 全彩、灰度叠加亮边 |
| zoom | 1 | UI 1～4；GPU 最小 1 | 中心采样缩放 |
| blueFilter | 0 | GPU 0～1 | 暖色偏移和蓝通道衰减 |
| denoise | 0 | GPU 0～1 | 保边邻域混合 |
| readingThreshold | 0 | 上传 ±0.25；Shader 有效 ±0.20 | 阅读阈值偏移 |
| strokeFill | 0.85 | GPU 0～1 | 阅读笔画填充和软边 |
| edgeThreshold | 0.08 | GPU 0.01～0.5 | 亮边检测阈值 |

brightness/contrast/saturation 的范围是 Demo UI 约定，GPU 上传未统一限制；调用方需校验范围及有限数值。当前 UI 未单独开放后三个阈值/笔画参数，使用默认值。

**这些参数并非在所有模式中都有相同效果：**

- 阅读分支使用去噪后的中心 raw 和原纹理邻域计算 ink，再用固定配色覆盖前面的调色/锐化结果。所以 brightness、contrast、saturation、blueFilter、sharpen、edgeEnhance 不直接改变当前 GPU 阅读输出；应调整 readingThreshold、strokeFill、denoise。
- 绿色滤色采用去噪、调色、锐化，但没有叠加全彩的 edgeMask。仅增加 edgeEnhance 会进入邻域分支，并不会产生亮边。
- 软件蓝光预设 20%、40%、60%、80% 对应 0.2、0.4、0.6、0.8，是视觉调色，不代表光学波长过滤率。
- 重置会恢复模式和全部增强滑块。语音动作也可能重置其它参数；产品若要求保留用户设置，参考 selectMode 仅替换 mode。

## 6. 不依赖 SDK 时的像素算法

使用 RGB 分量 0～1。Shader 未显式进行 sRGB 线性化；若目标框架自动在线性光空间计算，结果会不同。CPU 或其它 GPU 实现应保持颜色空间、采样、边界和执行顺序一致。

### 6.1 坐标、变焦和纹理

顶点 Shader 依次执行中心变焦、3×3 单应变换、Y 翻转、SurfaceTexture 矩阵：

```text
zoomUv = (uv - 0.5) / max(1,zoom) + 0.5
p = H × [zoomUv.x,zoomUv.y,1]
uv2 = p.xy / max(0.00001,p.z)
vTexCoord = SurfaceMatrix × [uv2.x,1-uv2.y,0,1]
```

普通增强 H 为单位矩阵。对比原图的 H 固定为单位矩阵，但左右共享 zoom，所以变焦同时影响左右。自定义 H 输入为行主序，SDK 上传 GLSL 前转列主序。

`uTexel=(1/sourceWidth,1/sourceHeight)`，不能用 View/半屏尺寸代替。纹理使用 LINEAR 和 CLAMP_TO_EDGE；中心坐标越界输出黑色，阅读偏移采样额外显式 clamp 到 0～1。

迁移普通 RGB 纹理时替换 `samplerExternalOES`，移除 OES 扩展，并重新约定 UV 原点和矩阵，避免重复翻转；修改后重新验证效果。

### 6.2 基础调色和快速分支

亮度函数为 `Y(c)=0.299R+0.587G+0.114B`。`tune(c)` 顺序如下：

```text
R = min(1,R+0.031×blueFilter)
G = min(1,G+0.012×blueFilter)
B = B×(1-0.70×blueFilter)
y = Y(c)
c = y+(c-y)×saturation
c = clamp((c-0.5)×contrast+0.5+brightness,0,1)
```

不是阅读模式且 denoise/sharpen/edgeEnhance 绝对值均不超过 `1e-5` 时，走快速分支，只 tune 后映射：全彩输出 c；灰度输出 `(Y,Y,Y)`；绿色滤色输出 `(0.25Y,Y,0.25Y)`，不是清零红蓝通道。

### 6.3 去噪、锐化和边缘

取中心四邻域原色 L/R/T/B，`N=(L+R+T+B)/4`：

```text
delta = maxChannel(abs(raw-N))
w = denoise×(1-smoothstep(0.04,0.24,delta))
raw = mix(raw,N,0.75×w)
c = tune(raw)
neighbor = (tune(L)+tune(R)+tune(T)+tune(B))/4
c = clamp(c+(c-neighbor)×sharpen,0,1)
eY = max(abs(Y(R)-Y(L)),abs(Y(B)-Y(T)))
eC = max(maxChannel(abs(R-L)),maxChannel(abs(B-T)))
edgeMask = smoothstep(edgeThreshold,edgeThreshold+0.10,max(eY,eC))
           × edgeEnhance
```

全彩输出 `clamp(c+0.65×edgeMask,0,1)`；灰度输出 `clamp(Y(c)+0.65×edgeMask,0,1)` 的三通道复制；绿色滤色输出 `(0.25Y(c),Y(c),0.25Y(c))`。去噪只更新中心 raw，邻域和远距离样本仍读取原纹理。

### 6.4 阅读模式：自适应字迹掩码

12 个阅读模式共用 readingInk，没有 OCR/字符识别步骤。算法主要针对较亮纸面上的暗笔画；输出黑底白字不代表自动支持任意原图极性。

1. 计算去噪后中心亮度 y，中心与四邻域的 nearMin/nearMax，以及原四邻域 nearMean。
2. 水平/垂直采样 ±4、±16、±32、±48 源纹素，另取 ±6 四个对角样本。各尺度对向样本的较小值用于 paper 估计，局部较大值用于 edgePaper。
3. 按 strokeFill 将中心向 nearMin 适当压暗，得到 thickY；软边宽度由 0.018 向 0.006 调整。
4. 动态阈值为 `min(paper-max(0.025,paper×0.12),nearMean+0.010)+readingThreshold`，再结合 smoothstep 软边及对比度门限形成掩码。
5. 结合局部边缘和较强对比度响应，保留细笔画、明显暗字。
6. readingFlatStep 比较远距离样本平坦程度和两侧亮度差，抑制大块明暗台阶的阴影误检。
7. 最后乘 `(1-shadow)`，再输出 `ink×smoothstep(0,0.5,ink)`，压低弱响应。

以上用于理解。逐像素复现应使用随文片元 Shader 中 readingSample、readingMask、readingSpan、readingFlatStep、readingInk 全部函数，不能替换成固定阈值二值化。

所有双色模式最终统一着色：

```glsl
vec3 outputColor = mix(backgroundColor,foregroundColor,ink);
```

ink=0 为背景、1 为字迹，中间值形成软边，所以并非严格只有两种 RGB。反色配对只交换前景/背景，无需重新计算掩码。

### 6.5 Uniform 设置清单

| Uniform | 设置 |
| --- | --- |
| uTexture | 输入纹理单元；OES 版绑定外部纹理 |
| uSurfaceMatrix | 当前 SurfaceTexture 变换矩阵 |
| uHomography | 无额外变换时单位矩阵 |
| uZoom | 至少 1 |
| uTexel | 1/源宽、1/源高 |
| uApplyEffects | 原图 0，增强 1 |
| uMode | 合法 ID 0～14 |
| uNeighborhoodEnabled | 阅读模式，或去噪/锐化/边缘绝对值大于 1e-5 时为 1 |
| uSyntheticTestPatternEnabled | 正常输入为 0 |
| 其它 uBrightness 等 | 对应参数，按第 5 节约束 |

不要依赖 Uniform 默认值。contrast/saturation/strokeFill 未上传而为零时结果会明显偏离；阅读模式必须启用邻域分支，否则不会执行阅读配色。

## 7. 输出与截图边界

GPU 主链路输出显示 Surface，不自动返回增强 YUV；GPU fps 也不是 native processFrame 的吞吐。

Demo 用 `PixelCopy.request(gpuView,bitmap,...)` 保存整个 GPU View，包含左右对比及留黑，不含外部参数控件。文件存到 `getExternalFilesDir(null)/screenshots`，外部目录不可用（返回 null）时使用内部 files 目录；名称含 mode、蓝光强度、标签和时间。需要单张增强图时关闭对比并明确裁剪范围，或单独实现离屏渲染。

SurfaceView 版 PixelCopy 要求 API 24+。等待有效帧后截图，处理失败结果并释放 Bitmap。Demo 在发起截图时记录参数，未将元数据与实际复制帧严格绑定；严格取证需在目标参数对应帧完成后截图。

页面保留 onImageAvailable/copyPackedYuv/processAndRender 等历史 CPU 方法，但当前会话只绑定 GPU Surface，没有创建该路径 ImageReader，也没有初始化该路径 enhanceSdk。不能直接视为可用回退链路。CPU 移植须另外核对 SDK 初始化、输出 Buffer 契约、Image 生命周期及背压，并验证效果差异。

## 8. 自动化与验收

| Intent extra | 类型 | 行为 |
| --- | --- | --- |
| eyealgo_mode | int | 合法模式 ID |
| eyealgo_blue_filter_percent | int | 限制 0～100 |
| eyealgo_quality_label | String | 日志、截图标签 |
| eyealgo_capture_width / eyealgo_capture_height | int | 一起设置正数；下次启动采集目标 |
| eyealgo_auto_start | boolean | Surface 就绪后申请权限并启动 |
| eyealgo_test_pattern | boolean | 启用合成图案并取消自动启动 |
| eyealgo_capture_evidence | boolean | 有状态变更后延迟 350ms 截图 |

仅传 capture_evidence 且无其它有效状态变更时会提前返回，不截图。350ms 不能代替首帧就绪判断。修改采集目标不会重建已有会话，需要停止后重启。

```powershell
adb shell am start -n com.rzxz.eyealgo.integrateddemo/.EnhanceActivity --ei eyealgo_mode 10 --es eyealgo_quality_label blue_white --ez eyealgo_auto_start true
```

运行中的 Activity 是否收到 onNewIntent 还取决于启动 flags/任务栈；当前 Manifest 未设置 singleTop。

建议移植验收：

1. **映射**：遍历 15 项，前景/背景不能反转，非法模式拒绝。
2. **颜色**：中性全彩保留输入；灰度三通道相等；绿色滤色保留亮度层次，R/B 约为 G 的四分之一。
3. **阅读**：真实纸面覆盖细字、粗字、阴影、低对比度、彩色背景和原图反相。检查断笔与背景误检，验证 readingThreshold/strokeFill 调整趋势。
4. **参数**：阅读不受普通调色直接影响；滤色不叠加全彩亮边；重置和语音入口状态一致。
5. **几何/生命周期**：圆形无拉伸、文字方向正确、左右同源；变焦、暂停恢复、方向变化、USB 断开恢复后无失效 Surface。
6. **性能**：记录 source/render 尺寸、mode、renderedFrames、frameCallbacks、droppedFrames、coalescedFrameCallbacks、fps、averageFrameMs、p95FrameMs。首帧及每 60 帧发布统计；耗时是 onDrawFrame 的 CPU 侧计时，不是 GPU 硬件计时或端到端延迟。
7. **像素对照**：固定输入、尺寸、参数、过滤和颜色空间再比较 SDK/移植版本。不同 GPU 精度应先约定误差，分别检查内部区域和软边。

**合成图案限制：** 当前 Shader 仅替换中心 raw，邻域及阅读远采样仍读 OES 纹理。因此适合排查遮挡、通道、快速调色，不足以独立验证阅读/去噪/锐化/边缘。自主实现可让所有采样读取同一测试纹理，再进行完整对照。

现有目录测试：

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests '*EnhanceModeCatalogTest'
```

该测试检查数量、名称/值对应及模式支持性，不覆盖 GPU 像素结果。本次文档整理未执行设备渲染或性能实测。

## 9. 问题排查与文件索引

| 现象 | 优先检查 |
| --- | --- |
| 有帧回调但黑屏 | Surface 是否就绪并同时加入 session/request；GL 错误和遮挡。Demo 注释记录 RK3588-S 上不透明 View background 遮住独立 GL Surface 的问题 |
| 参数已变画面不变 | Provider 是否仍返回旧状态；requestRender；是否仅改变 UI 下标 |
| 阅读没有双色 | ID 2～13，邻域分支为 1，完整 readingInk 函数 |
| 笔画/阴影与原版不同 | 源尺寸、uTexel、远采样、阈值、strokeFill、过滤和颜色空间 |
| 拉伸/倒置 | 面板居中适配、SurfaceMatrix、UV 原点、Y 翻转和 H |
| 截图没有增强层 | 使用 PixelCopy 并等待有效 GPU 帧 |

- [EnhanceModeCatalog.java](../app/src/main/java/com/rzxz/eyealgo/integrateddemo/EnhanceModeCatalog.java)：模式目录。
- [EnhanceActivity.java](../app/src/main/java/com/rzxz/eyealgo/integrateddemo/EnhanceActivity.java)：buildUi/currentOptions、startCamera/createCaptureSession、applyAutomationIntent、saveLatestEnhancedFrame、生命周期。
- [IntegratedVoiceBusinessAction.java](../app/src/main/java/com/rzxz/eyealgo/integrateddemo/IntegratedVoiceBusinessAction.java)：语音到部分显示模式的映射。
- [EnhanceModeCatalogTest.java](../app/src/test/java/com/rzxz/eyealgo/integrateddemo/EnhanceModeCatalogTest.java)：模式目录测试。
- [app/build.gradle](../app/build.gradle)：版本矩阵及依赖。
- AAR 类：ProcessOptions、GpuEnhanceView、GpuEnhanceView$CameraRenderer、GpuEffectPlan、ReadingInkShader。完整算法文本见随文 Shader。
