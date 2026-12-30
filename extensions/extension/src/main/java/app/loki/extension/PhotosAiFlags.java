/*
 * Adapted from bearinmind patches (https://github.com/bearinmindcat/morphe-patches), GPL-3.0.
 * Changes for Loki Patches (29 December 2026): Copyright (C) 2026 Lokesh Sparrow
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package app.loki.extension;

import java.util.function.BooleanSupplier;

/** Answers for Photos' own feature switches that a patch pins. */
public final class PhotosAiFlags {
    private PhotosAiFlags() {}

    /** A switch that is always on (Hide AI: Photos' own "Magic Editor off" switch). */
    public static final BooleanSupplier ON = new On();

    private static final class On implements BooleanSupplier {
        @Override
        public boolean getAsBoolean() {
            return true;
        }
    }
}
