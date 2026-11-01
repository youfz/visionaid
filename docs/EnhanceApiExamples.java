package com.rzxz.eyealgo.integrateddemo;

import com.rzxz.eyealgo.AlgoResult;
import com.rzxz.eyealgo.EyeEnhanceSdk;
import com.rzxz.eyealgo.FrameCallback;
import com.rzxz.eyealgo.ImageFrame;
import com.rzxz.eyealgo.ProcessOptions;

/** Actual image-enhancement calls used by {@link DemoActivity}. */
public final class EnhanceApiExamples {
    private EnhanceApiExamples() {
    }

    public static AlgoResult<Void> processAsync(
            EyeEnhanceSdk sdk, ImageFrame frame, FrameCallback callback) {
        return sdk.processFrameAsync(frame, ProcessOptions.defaults(), callback);
    }
}
