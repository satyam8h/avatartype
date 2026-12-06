/*
 * Copyright (C) 2011 The Android Open Source Project
 *
 * Modified by Avatartype (2026): takes plain key rectangles instead of AOSP Keyboard/Key
 * objects, no touch position correction, explicit close() instead of finalize(), and a
 * built-in QWERTY geometry for typing without real touch coordinates.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.inputmethod.keyboard;

import com.android.inputmethod.latin.utils.JniUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Key geometry handed to the native engine, so it knows which keys are next to each other
 * (used to correct presses of a neighbouring key).
 */
public final class ProximityInfo {
    // Must be equal to MAX_PROXIMITY_CHARS_SIZE in native/jni/src/defines.h
    public static final int MAX_PROXIMITY_CHARS_SIZE = 16;
    /** Number of key widths from current touch point to search for nearest keys. */
    private static final float SEARCH_DISTANCE = 1.2f;
    private static final int NOT_A_CODE = -1;
    private static final int CODE_SPACE = ' ';
    // Same grid as AOSP's config_keyboard_grid_width/height.
    public static final int DEFAULT_GRID_WIDTH = 32;
    public static final int DEFAULT_GRID_HEIGHT = 16;

    static {
        JniUtils.loadNativeLibrary();
    }

    /** One key: the code point it types and its rectangle in keyboard pixels. */
    public static final class KeyRect {
        public final int code;
        public final int x;
        public final int y;
        public final int width;
        public final int height;

        public KeyRect(final int code, final int x, final int y, final int width,
                final int height) {
            this.code = code;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
        }

        int squaredDistanceToEdge(final int px, final int py) {
            final int left = x;
            final int right = left + width;
            final int top = y;
            final int bottom = top + height;
            final int edgeX = px < left ? left : (px > right ? right : px);
            final int edgeY = py < top ? top : (py > bottom ? bottom : py);
            final int dx = px - edgeX;
            final int dy = py - edgeY;
            return dx * dx + dy * dy;
        }

        public int centerX() {
            return x + width / 2;
        }

        public int centerY() {
            return y + height / 2;
        }
    }

    // The signatures below must match the native method table registered in
    // libnative/latinime/com_android_inputmethod_keyboard_ProximityInfo.cpp.
    private static native long setProximityInfoNative(int displayWidth, int displayHeight,
            int gridWidth, int gridHeight, int mostCommonKeyWidth, int mostCommonKeyHeight,
            int[] proximityCharsArray, int keyCount, int[] keyXCoordinates, int[] keyYCoordinates,
            int[] keyWidths, int[] keyHeights, int[] keyCharCodes, float[] sweetSpotCenterXs,
            float[] sweetSpotCenterYs, float[] sweetSpotRadii);

    private static native void releaseProximityInfoNative(long nativeProximityInfo);

    private final int mGridWidth;
    private final int mGridHeight;
    private final int mGridSize;
    private final int mCellWidth;
    private final int mCellHeight;
    private final int mKeyboardMinWidth;
    private final int mKeyboardHeight;
    private final int mMostCommonKeyWidth;
    private final int mMostCommonKeyHeight;
    private final List<KeyRect> mKeys;
    private final List<KeyRect>[] mGridNeighbors;
    private long mNativeProximityInfo;

    @SuppressWarnings("unchecked")
    public ProximityInfo(final int gridWidth, final int gridHeight, final int minWidth,
            final int height, final int mostCommonKeyWidth, final int mostCommonKeyHeight,
            final List<KeyRect> keys) {
        mGridWidth = gridWidth;
        mGridHeight = gridHeight;
        mGridSize = mGridWidth * mGridHeight;
        mCellWidth = (minWidth + mGridWidth - 1) / mGridWidth;
        mCellHeight = (height + mGridHeight - 1) / mGridHeight;
        mKeyboardMinWidth = minWidth;
        mKeyboardHeight = height;
        mMostCommonKeyHeight = mostCommonKeyHeight;
        mMostCommonKeyWidth = mostCommonKeyWidth;
        mKeys = new ArrayList<>(keys);
        mGridNeighbors = new List[mGridSize];
        if (minWidth == 0 || height == 0) {
            return;
        }
        computeNearestNeighbors();
        mNativeProximityInfo = createNativeProximityInfo();
    }

    /**
     * A plain QWERTY layout (three letter rows, keys 100 x 150 px). Used to give the engine
     * key-neighbour information when real key positions aren't passed in.
     */
    public static ProximityInfo createQwerty() {
        final String[] rows = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
        final int[] rowOffsets = {0, 50, 150};
        final int keyWidth = 100;
        final int keyHeight = 150;
        final List<KeyRect> keys = new ArrayList<>();
        for (int r = 0; r < rows.length; r++) {
            final String row = rows[r];
            for (int i = 0; i < row.length(); i++) {
                keys.add(new KeyRect(row.charAt(i), rowOffsets[r] + i * keyWidth, r * keyHeight,
                        keyWidth, keyHeight));
            }
        }
        return new ProximityInfo(DEFAULT_GRID_WIDTH, DEFAULT_GRID_HEIGHT, 10 * keyWidth,
                rows.length * keyHeight, keyWidth, keyHeight, keys);
    }

    /** Key whose code is [code] (lower case), or null if there is none. */
    public KeyRect findKey(final int code) {
        for (final KeyRect key : mKeys) {
            if (key.code == code) {
                return key;
            }
        }
        return null;
    }

    public long getNativeProximityInfo() {
        return mNativeProximityInfo;
    }

    public void close() {
        if (mNativeProximityInfo != 0) {
            releaseProximityInfoNative(mNativeProximityInfo);
            mNativeProximityInfo = 0;
        }
    }

    private static boolean needsProximityInfo(final KeyRect key) {
        // Don't include special keys into ProximityInfo.
        return key.code >= CODE_SPACE;
    }

    private long createNativeProximityInfo() {
        final int[] proximityCharsArray = new int[mGridSize * MAX_PROXIMITY_CHARS_SIZE];
        Arrays.fill(proximityCharsArray, NOT_A_CODE);
        for (int i = 0; i < mGridSize; ++i) {
            final List<KeyRect> neighborKeys = mGridNeighbors[i];
            int infoIndex = i * MAX_PROXIMITY_CHARS_SIZE;
            final int end = infoIndex + MAX_PROXIMITY_CHARS_SIZE;
            for (final KeyRect neighborKey : neighborKeys) {
                if (!needsProximityInfo(neighborKey)) {
                    continue;
                }
                if (infoIndex >= end) {
                    break;
                }
                proximityCharsArray[infoIndex] = neighborKey.code;
                infoIndex++;
            }
        }

        int keyCount = 0;
        for (final KeyRect key : mKeys) {
            if (needsProximityInfo(key)) {
                keyCount++;
            }
        }
        final int[] keyXCoordinates = new int[keyCount];
        final int[] keyYCoordinates = new int[keyCount];
        final int[] keyWidths = new int[keyCount];
        final int[] keyHeights = new int[keyCount];
        final int[] keyCharCodes = new int[keyCount];
        int infoIndex = 0;
        for (final KeyRect key : mKeys) {
            if (!needsProximityInfo(key)) {
                continue;
            }
            keyXCoordinates[infoIndex] = key.x;
            keyYCoordinates[infoIndex] = key.y;
            keyWidths[infoIndex] = key.width;
            keyHeights[infoIndex] = key.height;
            keyCharCodes[infoIndex] = key.code;
            infoIndex++;
        }
        return setProximityInfoNative(mKeyboardMinWidth, mKeyboardHeight, mGridWidth,
                mGridHeight, mMostCommonKeyWidth, mMostCommonKeyHeight, proximityCharsArray,
                keyCount, keyXCoordinates, keyYCoordinates, keyWidths, keyHeights, keyCharCodes,
                null, null, null);
    }

    private void computeNearestNeighbors() {
        final int defaultWidth = mMostCommonKeyWidth;
        final int keyCount = mKeys.size();
        final int gridSize = mGridNeighbors.length;
        final int threshold = (int) (defaultWidth * SEARCH_DISTANCE);
        final int thresholdSquared = threshold * threshold;
        // Round-up so we don't have any pixels outside the grid
        final int lastPixelXCoordinate = mGridWidth * mCellWidth - 1;
        final int lastPixelYCoordinate = mGridHeight * mCellHeight - 1;
        final KeyRect[] neighborsFlatBuffer = new KeyRect[gridSize * keyCount];
        final int[] neighborCountPerCell = new int[gridSize];
        final int halfCellWidth = mCellWidth / 2;
        final int halfCellHeight = mCellHeight / 2;
        for (final KeyRect key : mKeys) {
            // See AOSP ProximityInfo#computeNearestNeighbors for how the cells are pre-selected.
            final int keyX = key.x;
            final int keyY = key.y;
            final int topPixelWithinThreshold = keyY - threshold;
            final int yDeltaToGrid = topPixelWithinThreshold % mCellHeight;
            final int yMiddleOfTopCell = topPixelWithinThreshold - yDeltaToGrid + halfCellHeight;
            final int yStart = Math.max(halfCellHeight,
                    yMiddleOfTopCell + (yDeltaToGrid <= halfCellHeight ? 0 : mCellHeight));
            final int yEnd = Math.min(lastPixelYCoordinate, keyY + key.height + threshold);

            final int leftPixelWithinThreshold = keyX - threshold;
            final int xDeltaToGrid = leftPixelWithinThreshold % mCellWidth;
            final int xMiddleOfLeftCell = leftPixelWithinThreshold - xDeltaToGrid + halfCellWidth;
            final int xStart = Math.max(halfCellWidth,
                    xMiddleOfLeftCell + (xDeltaToGrid <= halfCellWidth ? 0 : mCellWidth));
            final int xEnd = Math.min(lastPixelXCoordinate, keyX + key.width + threshold);

            int baseIndexOfCurrentRow = (yStart / mCellHeight) * mGridWidth + (xStart / mCellWidth);
            for (int centerY = yStart; centerY <= yEnd; centerY += mCellHeight) {
                int index = baseIndexOfCurrentRow;
                for (int centerX = xStart; centerX <= xEnd; centerX += mCellWidth) {
                    if (index >= 0 && index < gridSize
                            && key.squaredDistanceToEdge(centerX, centerY) < thresholdSquared) {
                        neighborsFlatBuffer[index * keyCount + neighborCountPerCell[index]] = key;
                        ++neighborCountPerCell[index];
                    }
                    ++index;
                }
                baseIndexOfCurrentRow += mGridWidth;
            }
        }

        for (int i = 0; i < gridSize; ++i) {
            final int indexStart = i * keyCount;
            final int indexEnd = indexStart + neighborCountPerCell[i];
            final ArrayList<KeyRect> neighbors = new ArrayList<>(indexEnd - indexStart);
            for (int index = indexStart; index < indexEnd; index++) {
                neighbors.add(neighborsFlatBuffer[index]);
            }
            mGridNeighbors[i] = neighbors;
        }
    }
}
