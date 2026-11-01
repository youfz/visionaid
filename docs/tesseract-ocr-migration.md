# Tesseract OCR 移植

## 来源与接入

从本地 `../../Tesseract4Android-master` 移植 `tesseract4android/src/main` 到
`third_party/tesseract4android`，保留上游 Java/JNI、CMake 和原生依赖源码及许可证。
上游标注版本为 Tesseract4Android 4.9.0，包含 Tesseract 5.5.1、Leptonica 1.85.0、
libjpeg 9f 和 libpng 1.6.48。上游说明保留在模块内的 `UPSTREAM_README.md`。

本项目使用 standard（无 OpenMP）实现，仅构建应用支持的 arm64-v8a。
构建使用 NDK 27.2.12479018、CMake 3.22.1，开启 16 KB 页支持，debug 也编译优化后的原生代码。
不依赖原项目目录或 JitPack。模块提供 JNI 类名、字段及回调的 R8 保留规则。

`AppContainer` 将 `OcrEngine` 的实现替换为 `TesseractOcrEngine`，移除原
`eye-algo-ocr-0.4.9-release.aar`。EyeAlgo Core/Enhance 继续用于图像增强。
未改变 Camera、ReadingViewModel、结果页、朗读、字体设置或导航逻辑。
同时移除未被代码使用、离线构建无法解析的 `com.baidu.paddle:lite_ocr_all:2.10.0` 声明；
Tesseract 不依赖 Paddle 运行库。

## 离线模型

模型来自官方 [tessdata_fast 4.1.0](https://github.com/tesseract-ocr/tessdata_fast/tree/4.1.0)，
采用 LSTM-only 模式，随 APK 放在 `assets/tessdata`，运行时无需下载。
许可证放在同一目录。首次选择对应语言时，原子复制到应用私有目录
`files/tesseract/tessdata-fast-4.1.0/tessdata`；模型更新时需更换该版本目录。

| 语言选项 | 模型 | SHA-256 |
| --- | --- | --- |
| 简体中文 | chi_sim.traineddata | a5fcb6f0db1e1d6d8522f39db4e848f05984669172e584e8d76b6b3141e1f730 |
| English | eng.traineddata | 7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2 |

输入沿用原业务已经完成方向校正的 RGBA 图片，通过现有 `RgbaPixels` 转换为 Bitmap。
使用自动页面分割 PSM_AUTO，不需要 OSD 模型。不会增加额外文字过滤或改写。
Tesseract 与原引擎的识别内容、分段、倾斜/旋转容错、速度可能不同；业务流程保持原状。

所有安装、初始化与推理均在后台 dispatcher 内执行；Mutex 保护非线程安全的 API。
同语言复用实例，切换语言释放旧实例；每次识别后清除图片和结果，保留模型数据。
空文本继续触发原业务的 NO_TEXT，异常继续触发 RECOGNITION_FAILED。

## 验证

```powershell
./gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest
./gradlew.bat :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.you.visionaid.data.ocr.TesseractOcrEngineTest
```

现有 ReadingViewModelTest 覆盖语言传递、空结果、识别失败和完成回调。
新增设备测试覆盖中英文实际识别、重复语言切换、空白图像无残留及并发请求。

本次验证：Debug APK、设备测试 APK 和 Release R8 混淆通过；Lint 为 0 errors、59 warnings；
已连接 arm64 设备上的 3 项 OCR 测试全部通过。除原有网络测试外，36 项本地测试全部通过。
完整 `testDebugUnitTest` 当前被既有 `NetworkModuleTest` 阻断：生产网络实现与相关依赖已被
注释，测试仍引用它们。验证时临时移开该测试文件并在完成后恢复，不改变网络业务或测试源码。
