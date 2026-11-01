package com.rzxz.eyealgo.integrateddemo;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Range;
import android.util.Rational;
import android.util.Size;
import android.util.Log;
import android.view.Surface;
import android.view.PixelCopy;
import android.view.TextureView;
import android.view.ViewGroup;
import android.view.Gravity;
import android.widget.Button;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.AdapterView;

import com.rzxz.eyealgo.AlgoResult;
import com.rzxz.eyealgo.EyeEnhanceSdk;
import com.rzxz.eyealgo.FrameResult;
import com.rzxz.eyealgo.ImageFrame;
import com.rzxz.eyealgo.PixelFormat;
import com.rzxz.eyealgo.ProcessOptions;
import com.rzxz.eyealgo.gpu.GpuEnhanceView;
import com.rzxz.eyealgo.gpu.GpuRenderStats;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Customer integration reference for Camera2 USB-camera acquisition and enhancement.
 *
 * <p>Camera2 writes directly to the Enhance AAR OES input surface. The GPU view draws the raw
 * image on the left and the enhanced image on the right without a per-frame Java YUV copy or
 * Bitmap conversion. PixelCopy is used for exact GPU-layer acceptance evidence.</p>
 */
public final class EnhanceActivity extends Activity {
    private static final String TAG = "EyeEnhanceDemo";
    private static final int CAMERA_PERMISSION_REQUEST = 100;
    // 1280x720 reduces Camera2 and composition bandwidth on RK3588-S. Device verification showed
    // visible OES frames at this profile after removing the opaque GLSurfaceView background.
    private static final int TARGET_WIDTH = 1280;
    private static final int TARGET_HEIGHT = 720;
    private static final String EXTRA_MODE = "eyealgo_mode";
    private static final String EXTRA_BLUE_FILTER_PERCENT = "eyealgo_blue_filter_percent";
    private static final String EXTRA_QUALITY_LABEL = "eyealgo_quality_label";
    private static final String EXTRA_CAPTURE_WIDTH = "eyealgo_capture_width";
    private static final String EXTRA_CAPTURE_HEIGHT = "eyealgo_capture_height";
    private static final String EXTRA_AUTO_START = "eyealgo_auto_start";
    private static final String EXTRA_TEST_PATTERN = "eyealgo_test_pattern";
    private static final String EXTRA_CAPTURE_EVIDENCE = "eyealgo_capture_evidence";
    private static final int MAX_RENDER_LONG_SIDE = 960;
    private static final long RENDER_INTERVAL_MS = 100L;
    private final ExecutorService enhanceWorker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean processing = new AtomicBoolean();

    private TextureView rawPreview;
    private FrameLayout rawPreviewContainer;
    private ImageView enhancedPreview;
    private GpuEnhanceView gpuView;
    private ScrollView scrollView;
    private TextView statusView;
    private TextView parameterView;
    private TextView enhancedLabel;
    private TextView qualityStateView;
    private TextView cameraControlView;
    private Spinner modeSpinner;
    private Spinner awbSpinner;
    private SeekBar brightnessBar;
    private SeekBar contrastBar;
    private SeekBar saturationBar;
    private SeekBar sharpenBar;
    private SeekBar edgeBar;
    private SeekBar denoiseBar;
    private SeekBar zoomBar;
    private SeekBar blueFilterBar;
    private SeekBar exposureBar;
    private Button startButton;
    private Button stopButton;

    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private ImageReader imageReader;
    private EyeEnhanceSdk enhanceSdk;
    private CaptureRequest.Builder previewRequest;
    private String cameraId;
    private Size captureSize;
    private long cameraFrames;
    private long processedFrames;
    private long droppedFrames;
    private long lastRenderMs;
    private long statsStartMs;
    private volatile int selectedMode = ProcessOptions.MODE_FULL_COLOR;
    private volatile float brightness = 0f;
    private volatile float contrast = 1f;
    private volatile float saturation = 1f;
    private volatile float sharpen = 0f;
    private volatile float edgeEnhance = 0f;
    private volatile float denoise = 0f;
    private volatile float zoom = 1f;
    private volatile float blueFilter = 0f;
    private volatile Bitmap latestEnhancedBitmap;
    private volatile GpuRenderStats lastGpuStats;
    private volatile String qualityLabel = "manual";
    private volatile boolean autoStartRequested;
    private volatile boolean syntheticPatternRequested;
    private int captureTargetWidth = TARGET_WIDTH;
    private int captureTargetHeight = TARGET_HEIGHT;
    private int[] availableAwbModes = new int[]{CaptureRequest.CONTROL_AWB_MODE_AUTO};
    private int selectedAwbMode = CaptureRequest.CONTROL_AWB_MODE_AUTO;
    private Range<Integer> exposureRange;
    private Rational exposureStep;
    private int selectedExposureCompensation;
    private Range<Integer> targetFpsRange;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        buildUi();
        gpuView.setCompareEnabled(true);
        gpuView.setProcessOptionsProvider(this::currentOptions);
        gpuView.setErrorListener((stage, message) ->
                log("GPU error stage=" + stage + ", message=" + safe(message)));
        gpuView.setInputSurfaceListener((surface, surfaceTexture) -> {
            log("GPU Camera2 input surface ready");
            if (syntheticPatternRequested) {
                runOnUiThread(this::drawGpuTestPattern);
            }
            if (autoStartRequested) {
                autoStartRequested = false;
                runOnUiThread(this::startCameraWithPermission);
            }
        });
        gpuView.setRenderStatsListener(stats -> {
            lastGpuStats = stats;
            cameraFrames = stats.frameCallbacks();
            processedFrames = stats.renderedFrames();
            droppedFrames = stats.droppedFrames();
            updateQualityStateText(stats);
            log(String.format(Locale.US,
                    "gpu source=%dx%d render=%dx%d mode=%d frames=%d callbacks=%d "
                            + "dropped=%d coalesced=%d fps=%.2f avgMs=%.2f p95Ms=%.2f",
                    stats.sourceWidth(), stats.sourceHeight(),
                    stats.renderWidth(), stats.renderHeight(), stats.mode(),
                    stats.renderedFrames(), stats.frameCallbacks(), stats.droppedFrames(),
                    stats.coalescedFrameCallbacks(), stats.fps(),
                    stats.averageFrameMs(), stats.p95FrameMs()));
        });
        applyLatestVoiceBusinessAction();
        applyAutomationIntent(getIntent());
    }

    private void buildUi() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(16), dp(16), dp(16));

        TextView title = new TextView(this);
        title.setText("EyeAlgo 图像增强 AAR Demo " + EyeEnhanceSdk.VERSION
                + " · App " + BuildConfig.VERSION_NAME + " · OES GPU 实时对比版");
        title.setTextSize(22f);
        content.addView(title, matchWrap());

        TextView note = new TextView(this);
        note.setText("真实 Camera2 外接相机直接输出到 Enhance AAR 的 OES GPU Surface。默认使用"
                + "1280x720 流畅档；左侧原始、"
                + "右侧增强均按相机原始宽高比显示；不再逐帧执行 Java YUV 拷贝和 Bitmap 转换。"
                + "GPU 数据是显示链路吞吐，"
                + "不等同于输出一张增强 YUV 文件。");
        note.setTextSize(14f);
        content.addView(note, matchWrap());

        enhancedLabel = new TextView(this);
        enhancedLabel.setText("GPU 对比：左=原始 Camera2，右=Enhance AAR 实时增强");
        content.addView(enhancedLabel, matchWrap());

        qualityStateView = new TextView(this);
        qualityStateView.setTextSize(14f);
        content.addView(qualityStateView, matchWrap());

        gpuView = new GpuEnhanceView(this);
        // GLSurfaceView owns a separate Surface. An opaque View background covers that Surface
        // on the target RK3588-S, hiding Camera2, enhanced output and even the GPU test pattern.
        content.addView(gpuView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(440)));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        startButton = new Button(this);
        startButton.setText("启动 USB Camera");
        startButton.setOnClickListener(view -> startCameraWithPermission());
        actions.addView(startButton, new LinearLayout.LayoutParams(0, dp(52), 1f));
        stopButton = new Button(this);
        stopButton.setText("停止");
        stopButton.setEnabled(false);
        stopButton.setOnClickListener(view -> stopCamera());
        actions.addView(stopButton, new LinearLayout.LayoutParams(0, dp(52), 1f));
        content.addView(actions, matchWrap());

        LinearLayout evidenceActions = horizontalRow();
        evidenceActions.addView(actionButton("保存 GPU 对比截图", view -> saveLatestEnhancedFrame()),
                weightedButtonParams());
        evidenceActions.addView(actionButton("恢复默认参数", view -> resetEnhanceOptions()),
                weightedButtonParams());
        content.addView(evidenceActions, matchWrap());

        content.addView(sectionLabel("显示模式（14 种客户模式 + 灰度诊断）"), matchWrap());
        modeSpinner = new Spinner(this);
        ArrayAdapter<String> modeAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, EnhanceModeCatalog.labels());
        modeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        modeSpinner.setAdapter(modeAdapter);
        modeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(
                    AdapterView<?> parent, android.view.View view, int position, long id) {
                if (position >= 0 && position < EnhanceModeCatalog.size()) {
                    selectedMode = EnhanceModeCatalog.valueAt(position);
                    updateParameterText();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        content.addView(modeSpinner, matchWrap());

        parameterView = new TextView(this);
        parameterView.setTextSize(14f);
        content.addView(parameterView, matchWrap());

        brightnessBar = addSlider(content, "亮度 [-1, 1]", 200, 100,
                value -> brightness = (value - 100) / 100f);
        contrastBar = addSlider(content, "对比度 [0, 3]", 300, 100,
                value -> contrast = value / 100f);
        saturationBar = addSlider(content, "饱和度 [0, 3]", 300, 100,
                value -> saturation = value / 100f);
        sharpenBar = addSlider(content, "锐化 [0, 2]", 200, 0,
                value -> sharpen = value / 100f);
        edgeBar = addSlider(content, "边缘增强 [0, 2]", 200, 0,
                value -> edgeEnhance = value / 100f);
        denoiseBar = addSlider(content, "边缘保持去噪 [0, 1]", 100, 0,
                value -> denoise = value / 100f);
        zoomBar = addSlider(content, "数字变焦 [1, 4]", 400, 100,
                value -> zoom = Math.max(100, value) / 100f);
        blueFilterBar = addSlider(content, "软件蓝光过滤 [0, 1]", 100, 0,
                value -> blueFilter = value / 100f);

        LinearLayout bluePresetsTop = horizontalRow();
        bluePresetsTop.addView(actionButton("低 20%", view -> setBlueFilterPreset(20)),
                weightedButtonParams());
        bluePresetsTop.addView(actionButton("中 40%", view -> setBlueFilterPreset(40)),
                weightedButtonParams());
        content.addView(bluePresetsTop, matchWrap());
        LinearLayout bluePresetsBottom = horizontalRow();
        bluePresetsBottom.addView(actionButton("高 60%", view -> setBlueFilterPreset(60)),
                weightedButtonParams());
        bluePresetsBottom.addView(actionButton("夜间 80%", view -> setBlueFilterPreset(80)),
                weightedButtonParams());
        content.addView(bluePresetsBottom, matchWrap());
        TextView blueBoundary = sectionLabel(
                "蓝光过滤仅为软件视觉效果，不代表波长过滤率、光学防护或医疗效果。");
        blueBoundary.setTextColor(0xFF6D4C41);
        content.addView(blueBoundary, matchWrap());

        content.addView(sectionLabel("Camera2 白平衡与曝光能力"), matchWrap());
        awbSpinner = new Spinner(this);
        ArrayAdapter<String> initialAwbAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item,
                new String[]{"AUTO（启动相机后读取能力）"});
        initialAwbAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        awbSpinner.setAdapter(initialAwbAdapter);
        awbSpinner.setEnabled(false);
        awbSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(
                    AdapterView<?> parent, android.view.View view, int position, long id) {
                if (!awbSpinner.isEnabled() || position < 0
                        || position >= availableAwbModes.length) {
                    return;
                }
                selectedAwbMode = availableAwbModes[position];
                applyCameraControls("AWB=" + awbModeName(selectedAwbMode));
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        content.addView(awbSpinner, matchWrap());

        exposureBar = addSeekBar(content, "曝光补偿（启动相机后读取范围）", 0, 0);
        exposureBar.setEnabled(false);
        exposureBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(
                    SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && exposureRange != null) {
                    selectedExposureCompensation = exposureRange.getLower() + progress;
                    updateCameraControlText();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {
            }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                if (seekBar.isEnabled()) {
                    applyCameraControls("exposure=" + selectedExposureCompensation);
                }
            }
        });
        content.addView(actionButton("恢复自动白平衡/曝光", view -> resetCameraControls()),
                matchWrap());
        cameraControlView = sectionLabel("相机控制：请先启动相机");
        content.addView(cameraControlView, matchWrap());

        updateParameterText();

        statusView = new TextView(this);
        statusView.setTextIsSelectable(true);
        statusView.setTextSize(13f);
        statusView.setText("点击“启动 USB Camera”开始。\n");
        content.addView(statusView, matchWrap());

        scrollView = new ScrollView(this);
        scrollView.addView(content);
        setContentView(scrollView);
    }

    private interface SliderValueListener {
        void onChanged(int value);
    }

    private SeekBar addSlider(
            LinearLayout parent,
            String label,
            int max,
            int progress,
            SliderValueListener listener) {
        SeekBar bar = addSeekBar(parent, label, max, progress);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(
                    SeekBar seekBar, int value, boolean fromUser) {
                listener.onChanged(value);
                updateParameterText();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {
            }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        return bar;
    }

    private SeekBar addSeekBar(LinearLayout parent, String label, int max, int progress) {
        TextView text = new TextView(this);
        text.setText(label);
        parent.addView(text, matchWrap());
        SeekBar bar = new SeekBar(this);
        bar.setMax(max);
        bar.setProgress(progress);
        parent.addView(bar, matchWrap());
        return bar;
    }

    private TextView sectionLabel(String value) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(14f);
        text.setPadding(0, dp(8), 0, dp(4));
        return text;
    }

    private LinearLayout horizontalRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private Button actionButton(String label, android.view.View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(listener);
        return button;
    }

    private LinearLayout.LayoutParams weightedButtonParams() {
        return new LinearLayout.LayoutParams(0, dp(48), 1f);
    }

    private void startCameraWithPermission() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                    new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION_REQUEST);
            return;
        }
        startCamera();
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != CAMERA_PERMISSION_REQUEST) {
            return;
        }
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            log("CAMERA permission denied; Camera2 cannot start");
        }
    }

    private void startCamera() {
        if (cameraDevice != null) {
            return;
        }
        if (gpuView == null || !gpuView.isInputSurfaceReady()) {
            log("GPU input surface is not ready");
            return;
        }
        cameraThread = new HandlerThread("eye-camera2");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
        cameraFrames = processedFrames = droppedFrames = 0L;
        statsStartMs = SystemClock.elapsedRealtime();
        lastRenderMs = 0L;

        CameraManager manager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        try {
            cameraId = findExternalCamera(manager);
            if (cameraId == null) {
                log("No unambiguous Camera2 USB camera found. Use a UVC adapter when the USB "
                        + "camera is not exposed or correctly identified by the device Camera HAL.");
                stopCamera();
                return;
            }
            CameraCharacteristics characteristics = manager.getCameraCharacteristics(cameraId);
            updateCameraCapabilities(cameraId, characteristics);
            captureSize = chooseCommonOutputSize(characteristics);
            if (captureSize == null) {
                log("External camera has no SurfaceTexture output size");
                stopCamera();
                return;
            }
            gpuView.setSourceSize(captureSize.getWidth(), captureSize.getHeight());
            SurfaceTexture inputTexture = gpuView.inputSurfaceTexture();
            if (inputTexture == null) {
                log("GPU SurfaceTexture unavailable");
                stopCamera();
                return;
            }
            inputTexture.setDefaultBufferSize(
                    captureSize.getWidth(), captureSize.getHeight());
            log("Opening Camera2 camera id=" + cameraId + ", capture="
                    + captureSize.getWidth() + "x" + captureSize.getHeight()
                    + ", output=OES_GPU_ZERO_COPY");
            manager.openCamera(cameraId, cameraStateCallback, cameraHandler);
            startButton.setEnabled(false);
            stopButton.setEnabled(true);
        } catch (CameraAccessException | SecurityException exception) {
            log("Open camera failed: " + exception.getClass().getSimpleName()
                    + " / " + safe(exception.getMessage()));
            stopCamera();
        }
    }

    private String findExternalCamera(CameraManager manager) throws CameraAccessException {
        String[] ids = manager.getCameraIdList();
        for (String id : ids) {
            Integer facing = manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING);
            if (facing != null && facing == CameraCharacteristics.LENS_FACING_EXTERNAL) {
                return id;
            }
        }
        // Some RK3588 external-camera HALs expose the USB camera without LENS_FACING_EXTERNAL.
        // A sole Camera2 device is unambiguous; do not guess when built-in cameras also exist.
        if (ids.length == 1) {
            log("Camera HAL did not mark id=" + ids[0]
                    + " as external; using the sole Camera2 device");
            return ids[0];
        }
        return null;
    }

    private Size chooseCommonOutputSize(CameraCharacteristics characteristics) {
        StreamConfigurationMap map =
                characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map == null) {
            return null;
        }
        Size[] preview = map.getOutputSizes(SurfaceTexture.class);
        if (preview == null || preview.length == 0) {
            return null;
        }
        List<Size> candidates = Arrays.asList(preview);
        StringBuilder supported = new StringBuilder("SurfaceTexture sizes:");
        for (Size value : candidates) {
            long minDuration = map.getOutputMinFrameDuration(SurfaceTexture.class, value);
            supported.append(' ').append(value.getWidth()).append('x')
                    .append(value.getHeight());
            if (minDuration > 0L) {
                supported.append('@').append(String.format(
                        Locale.US, "%.1f", 1_000_000_000.0 / minDuration));
            }
        }
        log(supported.toString());
        for (Size value : candidates) {
            if (value.getWidth() == captureTargetWidth
                    && value.getHeight() == captureTargetHeight) {
                return value;
            }
        }
        return candidates.stream()
                .filter(value -> value.getWidth() <= captureTargetWidth
                        && value.getHeight() <= captureTargetHeight)
                .max(Comparator.comparingLong(
                        value -> (long) value.getWidth() * value.getHeight()))
                .orElseGet(() -> candidates.stream()
                        .min(Comparator.comparingLong(
                                value -> (long) value.getWidth() * value.getHeight()))
                        .orElse(null));
    }

    private final CameraDevice.StateCallback cameraStateCallback =
            new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice camera) {
                    cameraDevice = camera;
                    createCaptureSession();
                }
                @Override public void onDisconnected(CameraDevice camera) {
                    log("Camera disconnected");
                    camera.close();
                    cameraDevice = null;
                    stopCamera();
                }
                @Override public void onError(CameraDevice camera, int error) {
                    log("Camera error=" + error);
                    camera.close();
                    cameraDevice = null;
                    stopCamera();
                }
            };

    private void createCaptureSession() {
        if (cameraDevice == null || gpuView == null || captureSize == null) {
            return;
        }
        Surface previewSurface = gpuView.inputSurface();
        if (previewSurface == null) {
            log("GPU input Surface unavailable");
            return;
        }
        List<Surface> outputs = Arrays.asList(previewSurface);
        try {
            CaptureRequest.Builder request =
                    cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(previewSurface);
            request.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
            previewRequest = request;
            setCameraControlValues(request);
            cameraDevice.createCaptureSession(outputs, new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession session) {
                    captureSession = session;
                    try {
                        session.setRepeatingRequest(previewRequest.build(), null, cameraHandler);
                        log("Camera2 repeating request started: OES_GPU_ZERO_COPY");
                    } catch (CameraAccessException exception) {
                        log("Start preview failed: " + safe(exception.getMessage()));
                    }
                }
                @Override public void onConfigureFailed(CameraCaptureSession session) {
                    log("Camera2 capture session configuration failed");
                }
            }, cameraHandler);
        } catch (CameraAccessException exception) {
            log("Create capture session failed: " + safe(exception.getMessage()));
        }
    }

    private void updateCameraCapabilities(
            String selectedCameraId, CameraCharacteristics characteristics) {
        int[] awbModes = characteristics.get(
                CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES);
        availableAwbModes = awbModes == null || awbModes.length == 0
                ? new int[]{CaptureRequest.CONTROL_AWB_MODE_AUTO}
                : Arrays.copyOf(awbModes, awbModes.length);
        Range<Integer> range = characteristics.get(
                CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
        Rational step = characteristics.get(
                CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
        exposureRange = range;
        exposureStep = step;
        selectedExposureCompensation = range != null
                && range.contains(0) ? 0 : range == null ? 0 : range.getLower();
        selectedAwbMode = containsMode(
                availableAwbModes, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                ? CaptureRequest.CONTROL_AWB_MODE_AUTO : availableAwbModes[0];
        Range<Integer>[] fpsRanges = characteristics.get(
                CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        targetFpsRange = chooseThirtyFpsRange(fpsRanges);

        List<String> labels = new ArrayList<>();
        int selectedIndex = 0;
        for (int index = 0; index < availableAwbModes.length; index++) {
            int mode = availableAwbModes[index];
            labels.add(awbModeName(mode));
            if (mode == selectedAwbMode) {
                selectedIndex = index;
            }
        }
        final int initialIndex = selectedIndex;
        runOnUiThread(() -> {
            ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                    android.R.layout.simple_spinner_item, labels);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            awbSpinner.setAdapter(adapter);
            awbSpinner.setEnabled(availableAwbModes.length > 0);
            awbSpinner.setSelection(initialIndex);

            boolean exposureSupported = range != null
                    && range.getUpper() > range.getLower();
            exposureBar.setEnabled(exposureSupported);
            if (exposureSupported) {
                exposureBar.setMax(range.getUpper() - range.getLower());
                exposureBar.setProgress(selectedExposureCompensation - range.getLower());
            } else {
                exposureBar.setMax(0);
                exposureBar.setProgress(0);
            }
            updateCameraControlText();
        });
        log("Camera controls cameraId=" + selectedCameraId
                + ", AWB=" + labels
                + ", exposureRange=" + range
                + ", exposureStep=" + step
                + ", fpsRanges=" + Arrays.toString(fpsRanges)
                + ", selectedFpsRange=" + targetFpsRange);
    }

    private void setCameraControlValues(CaptureRequest.Builder request) {
        if (request == null) {
            return;
        }
        if (containsMode(availableAwbModes, selectedAwbMode)) {
            request.set(CaptureRequest.CONTROL_AWB_MODE, selectedAwbMode);
        }
        if (exposureRange != null && exposureRange.contains(selectedExposureCompensation)) {
            request.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                    selectedExposureCompensation);
        }
        if (targetFpsRange != null) {
            request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, targetFpsRange);
        }
    }

    private static Range<Integer> chooseThirtyFpsRange(Range<Integer>[] ranges) {
        if (ranges == null || ranges.length == 0) {
            return null;
        }
        Range<Integer> best = null;
        for (Range<Integer> range : ranges) {
            if (range == null || !range.contains(30)) {
                continue;
            }
            if (best == null
                    || range.getLower() > best.getLower()
                    || (range.getLower().equals(best.getLower())
                    && range.getUpper() < best.getUpper())) {
                best = range;
            }
        }
        return best;
    }

    private void applyCameraControls(String reason) {
        Handler handler = cameraHandler;
        if (handler == null) {
            log("Camera control not applied: camera is not running (" + reason + ")");
            return;
        }
        handler.post(() -> {
            CameraCaptureSession session = captureSession;
            CaptureRequest.Builder request = previewRequest;
            if (session == null || request == null) {
                log("Camera control queued state unavailable: " + reason);
                return;
            }
            try {
                setCameraControlValues(request);
                session.setRepeatingRequest(request.build(), null, cameraHandler);
                log("Camera control applied: " + reason);
                runOnUiThread(this::updateCameraControlText);
            } catch (CameraAccessException | IllegalArgumentException exception) {
                log("Camera control failed: " + reason + " / " + safe(exception.getMessage()));
            }
        });
    }

    private void resetCameraControls() {
        selectedAwbMode = containsMode(
                availableAwbModes, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                ? CaptureRequest.CONTROL_AWB_MODE_AUTO : availableAwbModes[0];
        selectedExposureCompensation = exposureRange != null && exposureRange.contains(0)
                ? 0 : exposureRange == null ? 0 : exposureRange.getLower();
        int awbIndex = 0;
        for (int index = 0; index < availableAwbModes.length; index++) {
            if (availableAwbModes[index] == selectedAwbMode) {
                awbIndex = index;
                break;
            }
        }
        if (awbSpinner != null) {
            awbSpinner.setSelection(awbIndex);
        }
        if (exposureBar != null && exposureRange != null) {
            exposureBar.setProgress(selectedExposureCompensation - exposureRange.getLower());
        }
        applyCameraControls("reset AUTO/default");
        updateCameraControlText();
    }

    private void updateCameraControlText() {
        if (cameraControlView == null) {
            return;
        }
        float ev = exposureStep == null
                ? 0f : selectedExposureCompensation * exposureStep.floatValue();
        boolean exposureSupported = exposureRange != null
                && exposureRange.getUpper() > exposureRange.getLower();
        cameraControlView.setText(String.format(Locale.US,
                "相机控制：AWB=%s，曝光范围=%s，当前 index=%d（%+.3fEV），手动曝光=%s",
                awbModeName(selectedAwbMode), exposureRange,
                selectedExposureCompensation, ev,
                exposureSupported ? "可用" : "N/A"));
    }

    private static boolean containsMode(int[] modes, int target) {
        if (modes == null) {
            return false;
        }
        for (int mode : modes) {
            if (mode == target) {
                return true;
            }
        }
        return false;
    }

    private static String awbModeName(int mode) {
        switch (mode) {
            case CaptureRequest.CONTROL_AWB_MODE_OFF: return "OFF";
            case CaptureRequest.CONTROL_AWB_MODE_AUTO: return "AUTO";
            case CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT: return "INCANDESCENT";
            case CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT: return "FLUORESCENT";
            case CaptureRequest.CONTROL_AWB_MODE_WARM_FLUORESCENT: return "WARM_FLUORESCENT";
            case CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT: return "DAYLIGHT";
            case CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT: return "CLOUDY_DAYLIGHT";
            case CaptureRequest.CONTROL_AWB_MODE_TWILIGHT: return "TWILIGHT";
            case CaptureRequest.CONTROL_AWB_MODE_SHADE: return "SHADE";
            default: return "MODE_" + mode;
        }
    }

    private void onImageAvailable(ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) {
                return;
            }
            cameraFrames++;
            if (!processing.compareAndSet(false, true)) {
                droppedFrames++;
                return;
            }
            final int width = image.getWidth();
            final int height = image.getHeight();
            final long timestampNs = image.getTimestamp();
            final PackedYuvFrame packedFrame = copyPackedYuv(image);
            enhanceWorker.execute(
                    () -> processAndRender(packedFrame, width, height, timestampNs));
        } catch (RuntimeException exception) {
            processing.set(false);
            log("Acquire frame failed: " + safe(exception.getMessage()));
        } finally {
            if (image != null) {
                image.close();
            }
        }
    }

    private static PackedYuvFrame copyPackedYuv(Image image) {
        Image.Plane[] planes = image.getPlanes();
        if (planes == null || planes.length == 0) {
            throw new IllegalArgumentException("YUV image has no planes");
        }
        int width = image.getWidth();
        int height = image.getHeight();
        ByteBuffer y = copyPackedPlane(planes[0], width, height);
        int chromaWidth = (width + 1) / 2;
        int chromaHeight = (height + 1) / 2;
        ByteBuffer u = planes.length > 1
                ? copyPackedPlane(planes[1], chromaWidth, chromaHeight) : null;
        ByteBuffer v = planes.length > 2
                ? copyPackedPlane(planes[2], chromaWidth, chromaHeight) : null;
        return new PackedYuvFrame(y, u, v, chromaWidth, u != null && v != null);
    }

    private static ByteBuffer copyPackedPlane(
            Image.Plane plane, int width, int height) {
        ByteBuffer source = plane.getBuffer();
        int base = source.position();
        int rowStride = plane.getRowStride();
        int pixelStride = plane.getPixelStride();
        ByteBuffer packed = ByteBuffer.allocateDirect(width * height);
        int limit = source.limit();
        for (int yIndex = 0; yIndex < height; yIndex++) {
            int row = base + yIndex * rowStride;
            for (int x = 0; x < width; x++) {
                int sourceIndex = row + x * pixelStride;
                if (sourceIndex >= limit) {
                    throw new IllegalArgumentException(
                            "YUV plane buffer is shorter than declared strides");
                }
                packed.put(source.get(sourceIndex));
            }
        }
        packed.rewind();
        return packed;
    }

    private static final class PackedYuvFrame {
        final ByteBuffer y;
        final ByteBuffer u;
        final ByteBuffer v;
        final int chromaStride;
        final boolean fullColor;

        PackedYuvFrame(
                ByteBuffer y,
                ByteBuffer u,
                ByteBuffer v,
                int chromaStride,
                boolean fullColor) {
            this.y = y;
            this.u = u;
            this.v = v;
            this.chromaStride = chromaStride;
            this.fullColor = fullColor;
        }
    }

    private void processAndRender(
            PackedYuvFrame packed, int width, int height, long timestampNs) {
        try {
            EyeEnhanceSdk sdk = enhanceSdk;
            if (sdk == null) {
                droppedFrames++;
                return;
            }
            ImageFrame frame = ImageFrame.builder(PixelFormat.YUV_420_888, width, height)
                    .timestampNs(timestampNs)
                    .yuvPlanes(
                            packed.y,
                            packed.fullColor ? packed.u : null,
                            packed.fullColor ? packed.v : null,
                            width,
                            packed.fullColor ? packed.chromaStride : 0,
                            packed.fullColor ? 1 : 0)
                    .build();
            ProcessOptions options = currentOptions();
            AlgoResult<FrameResult> result = sdk.processFrame(frame, options);
            if (!result.isOk() || result.data() == null) {
                droppedFrames++;
                log("processFrame failed: code=" + result.code()
                        + ", message=" + result.message());
                return;
            }
            processedFrames++;
            long nowMs = SystemClock.elapsedRealtime();
            if (nowMs - lastRenderMs >= RENDER_INTERVAL_MS) {
                lastRenderMs = nowMs;
                Bitmap bitmap = packed.fullColor
                        ? yuvBitmap(packed, width, height)
                        : lumaBitmap(packed.y, width, height);
                latestEnhancedBitmap = bitmap;
                runOnUiThread(() -> {
                    enhancedPreview.setImageBitmap(bitmap);
                    enhancedLabel.setText(packed.fullColor
                            ? "SDK 增强输出（完整 YUV 彩色）"
                            : "SDK 增强输出（相机色度不可用，Y 平面灰度回退）");
                });
            }
            if (processedFrames == 1L || processedFrames % 30L == 0L) {
                long elapsedMs = Math.max(1L, nowMs - statsStartMs);
                double fps = processedFrames * 1000.0 / elapsedMs;
                FrameResult data = result.data();
                log(String.format(
                        Locale.US,
                        "frames camera=%d processed=%d dropped=%d sdkFps=%.1f "
                                + "capture=%dx%d process=%dx%d output=%dx%d "
                                + "latencyMs=%d backend=%s mode=%d fullColor=%s",
                        cameraFrames,
                        processedFrames,
                        droppedFrames,
                        fps,
                        width,
                        height,
                        data.inputWidth(),
                        data.inputHeight(),
                        data.outputWidth(),
                        data.outputHeight(),
                        data.latencyMs(),
                        data.backend(),
                        options.mode(),
                        packed.fullColor));
            }
        } finally {
            processing.set(false);
        }
    }

    private ProcessOptions currentOptions() {
        return new ProcessOptions(
                selectedMode,
                brightness,
                contrast,
                saturation,
                sharpen,
                edgeEnhance,
                zoom,
                blueFilter,
                denoise,
                ProcessOptions.DEFAULT_READING_THRESHOLD,
                ProcessOptions.DEFAULT_STROKE_FILL,
                ProcessOptions.DEFAULT_EDGE_THRESHOLD);
    }

    private Bitmap yuvBitmap(PackedYuvFrame frame, int width, int height) {
        int sample = Math.max(1, (Math.max(width, height) + MAX_RENDER_LONG_SIDE - 1)
                / MAX_RENDER_LONG_SIDE);
        int outWidth = (width + sample - 1) / sample;
        int outHeight = (height + sample - 1) / sample;
        int[] pixels = new int[outWidth * outHeight];
        for (int y = 0; y < outHeight; y++) {
            int sourceY = Math.min(height - 1, y * sample);
            for (int x = 0; x < outWidth; x++) {
                int sourceX = Math.min(width - 1, x * sample);
                int yValue = frame.y.get(sourceY * width + sourceX) & 0xFF;
                int chromaOffset = (sourceY / 2) * frame.chromaStride + sourceX / 2;
                int uValue = frame.u.get(chromaOffset) & 0xFF;
                int vValue = frame.v.get(chromaOffset) & 0xFF;
                pixels[y * outWidth + x] = yuvToArgb(yValue, uValue, vValue);
            }
        }
        return Bitmap.createBitmap(pixels, outWidth, outHeight, Bitmap.Config.ARGB_8888);
    }

    private static int yuvToArgb(int yValue, int uValue, int vValue) {
        int c = Math.max(0, yValue - 16);
        int d = uValue - 128;
        int e = vValue - 128;
        int red = clampByte((298 * c + 409 * e + 128) >> 8);
        int green = clampByte((298 * c - 100 * d - 208 * e + 128) >> 8);
        int blue = clampByte((298 * c + 516 * d + 128) >> 8);
        return 0xFF000000 | red << 16 | green << 8 | blue;
    }

    private static int clampByte(int value) {
        return Math.max(0, Math.min(255, value));
    }

    private Bitmap lumaBitmap(ByteBuffer luma, int width, int height) {
        int sample = Math.max(1, (Math.max(width, height) + MAX_RENDER_LONG_SIDE - 1)
                / MAX_RENDER_LONG_SIDE);
        int outWidth = (width + sample - 1) / sample;
        int outHeight = (height + sample - 1) / sample;
        int[] pixels = new int[outWidth * outHeight];
        for (int y = 0; y < outHeight; y++) {
            int sourceY = Math.min(height - 1, y * sample);
            for (int x = 0; x < outWidth; x++) {
                int sourceX = Math.min(width - 1, x * sample);
                int value = luma.get(sourceY * width + sourceX) & 0xFF;
                pixels[y * outWidth + x] =
                        0xFF000000 | value << 16 | value << 8 | value;
            }
        }
        return Bitmap.createBitmap(pixels, outWidth, outHeight, Bitmap.Config.ARGB_8888);
    }

    private void stopCamera() {
        CameraCaptureSession session = captureSession;
        captureSession = null;
        previewRequest = null;
        if (session != null) {
            try {
                session.stopRepeating();
            } catch (CameraAccessException | IllegalStateException ignored) {
            }
            session.close();
        }
        CameraDevice camera = cameraDevice;
        cameraDevice = null;
        if (camera != null) {
            camera.close();
        }
        ImageReader reader = imageReader;
        imageReader = null;
        if (reader != null) {
            reader.close();
        }
        EyeEnhanceSdk sdk = enhanceSdk;
        enhanceSdk = null;
        if (sdk != null) {
            sdk.close();
        }
        HandlerThread thread = cameraThread;
        cameraThread = null;
        cameraHandler = null;
        if (thread != null) {
            thread.quitSafely();
        }
        processing.set(false);
        runOnUiThread(() -> {
            startButton.setEnabled(true);
            stopButton.setEnabled(false);
            enhancedLabel.setText("SDK 增强输出（相机已停止）");
        });
    }

    private void updateParameterText() {
        if (parameterView == null) {
            return;
        }
        parameterView.setText(String.format(
                Locale.US,
                "mode=%d，brightness=%.2f，contrast=%.2f，saturation=%.2f，"
                        + "sharpen=%.2f，edge=%.2f，denoise=%.2f，zoom=%.2f，blueFilter=%.2f",
                selectedMode, brightness, contrast, saturation, sharpen,
                edgeEnhance, denoise, zoom, blueFilter));
        updateQualityStateText(lastGpuStats);
    }

    private void updateQualityStateText(GpuRenderStats stats) {
        if (qualityStateView == null) {
            return;
        }
        String modeName = EnhanceModeCatalog.labelFor(selectedMode);
        String capture = captureSize == null
                ? captureTargetWidth + "x" + captureTargetHeight + "(目标)"
                : captureSize.getWidth() + "x" + captureSize.getHeight();
        String performance = stats == null
                ? "capture=" + capture + "，GPU stats=等待 60 帧窗口"
                : String.format(Locale.US,
                        "capture=%s callbacks=%d GPU fps=%.2f avg=%.2fms p95=%.2fms "
                                + "rendered=%d dropped=%d",
                        capture, stats.frameCallbacks(),
                        stats.fps(), stats.averageFrameMs(), stats.p95FrameMs(),
                        stats.renderedFrames(), stats.droppedFrames());
        qualityStateView.setText(String.format(Locale.US,
                "验收状态：label=%s，mode=%d/%s，blueFilter=%.2f，%s",
                qualityLabel, selectedMode, modeName, blueFilter, performance));
    }

    private void setBlueFilterPreset(int percent) {
        int safePercent = Math.max(0, Math.min(100, percent));
        blueFilter = safePercent / 100f;
        if (blueFilterBar != null) {
            blueFilterBar.setProgress(safePercent);
        }
        updateParameterText();
        log("Software blue-filter preset=" + safePercent + "%");
    }

    private void resetEnhanceOptions() {
        selectedMode = ProcessOptions.MODE_FULL_COLOR;
        brightness = 0f;
        contrast = 1f;
        saturation = 1f;
        sharpen = 0f;
        edgeEnhance = 0f;
        denoise = 0f;
        zoom = 1f;
        blueFilter = 0f;
        if (modeSpinner != null) modeSpinner.setSelection(0);
        if (brightnessBar != null) brightnessBar.setProgress(100);
        if (contrastBar != null) contrastBar.setProgress(100);
        if (saturationBar != null) saturationBar.setProgress(100);
        if (sharpenBar != null) sharpenBar.setProgress(0);
        if (edgeBar != null) edgeBar.setProgress(0);
        if (denoiseBar != null) denoiseBar.setProgress(0);
        if (zoomBar != null) zoomBar.setProgress(100);
        if (blueFilterBar != null) blueFilterBar.setProgress(0);
        updateParameterText();
        log("Enhancement options reset to neutral defaults");
    }

    private void applyLatestVoiceBusinessAction() {
        IntegratedVoiceBusinessAction action = IntegratedBusinessActionStore.latest(this);
        if (action == null) {
            return;
        }
        selectedMode = action.enhanceMode();
        brightness = 0f;
        contrast = 1f;
        saturation = 1f;
        sharpen = 0f;
        edgeEnhance = action.edgePercent() / 100f;
        denoise = 0f;
        zoom = action.zoomPercent() / 100f;
        blueFilter = 0f;
        qualityLabel = "speech_" + action.commandId();

        int modeIndex = EnhanceModeCatalog.indexOf(selectedMode);
        if (modeSpinner != null && modeIndex >= 0) modeSpinner.setSelection(modeIndex);
        if (brightnessBar != null) brightnessBar.setProgress(100);
        if (contrastBar != null) contrastBar.setProgress(100);
        if (saturationBar != null) saturationBar.setProgress(100);
        if (sharpenBar != null) sharpenBar.setProgress(0);
        if (edgeBar != null) edgeBar.setProgress(action.edgePercent());
        if (denoiseBar != null) denoiseBar.setProgress(0);
        if (zoomBar != null) zoomBar.setProgress(action.zoomPercent());
        if (blueFilterBar != null) blueFilterBar.setProgress(0);
        updateParameterText();
        log("VOICE_BUSINESS_ACTION_APPLIED commandId=" + action.commandId()
                + ", label=" + action.label()
                + ", mode=" + action.enhanceMode()
                + ", zoom=" + zoom
                + ", edge=" + edgeEnhance
                + ", savedAtMs=" + IntegratedBusinessActionStore.updatedAtMs(this));
    }

    private void saveLatestEnhancedFrame() {
        GpuEnhanceView view = gpuView;
        if (view == null || view.getWidth() <= 0 || view.getHeight() <= 0) {
            log("Screenshot not saved: GPU view is unavailable");
            return;
        }
        Bitmap bitmap = Bitmap.createBitmap(
                view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        int captureMode = selectedMode;
        float captureBlueFilter = blueFilter;
        String captureLabel = qualityLabel;
        PixelCopy.request(view, bitmap, result -> {
            if (result != PixelCopy.SUCCESS) {
                bitmap.recycle();
                log("Screenshot save failed: PixelCopy result=" + result);
                return;
            }
            saveGpuBitmap(bitmap, captureMode, captureBlueFilter, captureLabel);
        }, new Handler(getMainLooper()));
    }

    private void saveGpuBitmap(
            Bitmap bitmap, int captureMode, float captureBlueFilter, String captureLabel) {
        File root = getExternalFilesDir(null);
        File directory = new File(root == null ? getFilesDir() : root, "screenshots");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            bitmap.recycle();
            log("Screenshot not saved: cannot create " + directory.getAbsolutePath());
            return;
        }
        String safeLabel = safe(captureLabel).replaceAll("[^A-Za-z0-9._-]", "_");
        File output = new File(directory, "enhance_gpu_"
                + safeLabel + "_mode" + captureMode
                + "_blue" + Math.round(captureBlueFilter * 100f) + "_"
                + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date())
                + ".png");
        enhanceWorker.execute(() -> {
            try (FileOutputStream stream = new FileOutputStream(output)) {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                    throw new IOException("Bitmap.compress returned false");
                }
                log("Screenshot saved: " + output.getAbsolutePath()
                        + ", mode=" + captureMode
                        + ", blueFilter=" + captureBlueFilter
                        + ", label=" + captureLabel);
            } catch (IOException exception) {
                log("Screenshot save failed: " + safe(exception.getMessage()));
            } finally {
                bitmap.recycle();
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyAutomationIntent(intent);
    }

    private void applyAutomationIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        boolean changed = false;
        if (intent.hasExtra(EXTRA_MODE)) {
            int requestedMode = intent.getIntExtra(EXTRA_MODE, ProcessOptions.MODE_FULL_COLOR);
            int index = EnhanceModeCatalog.indexOf(requestedMode);
            if (index >= 0) {
                selectedMode = requestedMode;
                if (modeSpinner != null) {
                    modeSpinner.setSelection(index);
                }
                changed = true;
            } else {
                log("QUALITY_STATE rejected invalid mode=" + requestedMode);
            }
        }
        if (intent.hasExtra(EXTRA_BLUE_FILTER_PERCENT)) {
            int percent = intent.getIntExtra(EXTRA_BLUE_FILTER_PERCENT, 0);
            setBlueFilterPreset(percent);
            changed = true;
        }
        if (intent.hasExtra(EXTRA_QUALITY_LABEL)) {
            qualityLabel = safe(intent.getStringExtra(EXTRA_QUALITY_LABEL));
            changed = true;
        }
        if (intent.hasExtra(EXTRA_CAPTURE_WIDTH)
                && intent.hasExtra(EXTRA_CAPTURE_HEIGHT)) {
            int requestedWidth = intent.getIntExtra(EXTRA_CAPTURE_WIDTH, TARGET_WIDTH);
            int requestedHeight = intent.getIntExtra(EXTRA_CAPTURE_HEIGHT, TARGET_HEIGHT);
            if (requestedWidth > 0 && requestedHeight > 0) {
                captureTargetWidth = requestedWidth;
                captureTargetHeight = requestedHeight;
                changed = true;
            } else {
                log("QUALITY_STATE rejected invalid capture target="
                        + requestedWidth + "x" + requestedHeight);
            }
        }
        if (intent.getBooleanExtra(EXTRA_AUTO_START, false)) {
            autoStartRequested = true;
            changed = true;
        }
        if (intent.getBooleanExtra(EXTRA_TEST_PATTERN, false)) {
            syntheticPatternRequested = true;
            autoStartRequested = false;
            changed = true;
        }
        if (!changed) {
            return;
        }
        updateParameterText();
        GpuEnhanceView view = gpuView;
        if (view != null) {
            view.requestRender();
        }
        ScrollView scroll = scrollView;
        if (scroll != null) {
            scroll.post(() -> scroll.scrollTo(0, 0));
        }
        log(String.format(Locale.US,
                "QUALITY_STATE label=%s mode=%d blueFilter=%.2f captureTarget=%dx%d",
                qualityLabel, selectedMode, blueFilter,
                captureTargetWidth, captureTargetHeight));
        if (autoStartRequested && gpuView != null && gpuView.isInputSurfaceReady()) {
            autoStartRequested = false;
            gpuView.post(this::startCameraWithPermission);
        }
        if (syntheticPatternRequested && gpuView != null && gpuView.isInputSurfaceReady()) {
            gpuView.post(this::drawGpuTestPattern);
        }
        if (intent.getBooleanExtra(EXTRA_CAPTURE_EVIDENCE, false) && gpuView != null) {
            gpuView.postDelayed(this::saveLatestEnhancedFrame, 350L);
        }
    }

    private void drawGpuTestPattern() {
        GpuEnhanceView view = gpuView;
        if (view == null || !view.isInputSurfaceReady()) {
            log("QUALITY_TEST_PATTERN skipped: GPU input surface unavailable");
            return;
        }
        final int width = 1280;
        final int height = 720;
        view.setSourceSize(width, height);
        view.setSyntheticTestPatternEnabled(true);
        log("QUALITY_TEST_PATTERN enabled 1280x720 RGB bars, gray ramp and edge grid");
    }

    private void log(String line) {
        Log.i(TAG, line);
        runOnUiThread(() -> {
            if (statusView == null) {
                return;
            }
            statusView.append(line + "\n");
            if (statusView.getLineCount() > 80) {
                statusView.setText(line + "\n");
            }
        });
    }

    private void updateRawPreviewAspectRatio() {
        Size size = captureSize;
        if (rawPreviewContainer == null || rawPreview == null || size == null) {
            return;
        }
        rawPreviewContainer.post(() -> {
            int containerWidth = rawPreviewContainer.getWidth();
            int containerHeight = rawPreviewContainer.getHeight();
            if (containerWidth <= 0 || containerHeight <= 0) {
                return;
            }
            int[] fitted = calculateFitCenterSize(
                    containerWidth,
                    containerHeight,
                    size.getWidth(),
                    size.getHeight());
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    fitted[0], fitted[1], Gravity.CENTER);
            rawPreview.setLayoutParams(params);
        });
    }

    static int[] calculateFitCenterSize(
            int containerWidth,
            int containerHeight,
            int contentWidth,
            int contentHeight) {
        if (containerWidth <= 0 || containerHeight <= 0
                || contentWidth <= 0 || contentHeight <= 0) {
            throw new IllegalArgumentException("Preview dimensions must be positive");
        }
        int width;
        int height;
        if ((long) containerWidth * contentHeight
                > (long) containerHeight * contentWidth) {
            height = containerHeight;
            width = Math.max(1, Math.round(
                    (float) containerHeight * contentWidth / contentHeight));
        } else {
            width = containerWidth;
            height = Math.max(1, Math.round(
                    (float) containerWidth * contentHeight / contentWidth));
        }
        return new int[]{Math.min(width, containerWidth), Math.min(height, containerHeight)};
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (gpuView != null) {
            gpuView.onResume();
        }
    }

    @Override
    protected void onPause() {
        stopCamera();
        if (gpuView != null) {
            gpuView.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        stopCamera();
        if (gpuView != null) {
            gpuView.release();
        }
        enhanceWorker.shutdownNow();
        super.onDestroy();
    }
}
