package com.rzxz.eyealgo.integrateddemo;

import com.rzxz.eyealgo.ProcessOptions;

/** Single catalog used by the UI, speech actions and unit tests. */
final class EnhanceModeCatalog {
    private static final String[] LABELS = new String[]{
            "全彩", "灰度（诊断）", "黑底白字", "白底黑字", "黑底绿字", "绿底黑字",
            "黑底黄字", "黄底黑字", "蓝底红字", "红底蓝字", "蓝底白字", "白底蓝字",
            "蓝底黄字", "黄底蓝字", "绿色滤色"
    };
    private static final int[] VALUES = new int[]{
            ProcessOptions.MODE_FULL_COLOR,
            ProcessOptions.MODE_GRAYSCALE,
            ProcessOptions.MODE_WHITE_ON_BLACK,
            ProcessOptions.MODE_BLACK_ON_WHITE,
            ProcessOptions.MODE_GREEN_ON_BLACK,
            ProcessOptions.MODE_BLACK_ON_GREEN,
            ProcessOptions.MODE_YELLOW_ON_BLACK,
            ProcessOptions.MODE_BLACK_ON_YELLOW,
            ProcessOptions.MODE_RED_ON_BLUE,
            ProcessOptions.MODE_BLUE_ON_RED,
            ProcessOptions.MODE_WHITE_ON_BLUE,
            ProcessOptions.MODE_BLUE_ON_WHITE,
            ProcessOptions.MODE_YELLOW_ON_BLUE,
            ProcessOptions.MODE_BLUE_ON_YELLOW,
            ProcessOptions.MODE_GREEN_FILTER
    };

    private EnhanceModeCatalog() { }

    static String[] labels() {
        return LABELS.clone();
    }

    static int size() {
        return VALUES.length;
    }

    static int valueAt(int index) {
        return VALUES[index];
    }

    static int indexOf(int mode) {
        for (int index = 0; index < VALUES.length; index++) {
            if (VALUES[index] == mode) {
                return index;
            }
        }
        return -1;
    }

    static String labelFor(int mode) {
        int index = indexOf(mode);
        return index < 0 ? "mode=" + mode : LABELS[index];
    }
}
