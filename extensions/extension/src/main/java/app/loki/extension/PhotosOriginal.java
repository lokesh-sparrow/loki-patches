/*
 * Copyright (C) 2027 Lokesh Sparrow
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.loki.extension;

/**
 * A cloud-only video's exact original, for "REQUIRE_ORIGINAL_BYTES" requests to Photos' provider. Photos can answer
 * those with something else in two ways:
 * - Its file cache goes by the video alone, not by the size. After a small version was asked for (a preview on the
 *   Storage audit page, or a share), that small file is also the answer to "the original".
 * - It uses Google's "-dv" address when it knows one, which Google documents as "a high quality, transcoded version of
 *   the original video". Without it Photos asks Google for the download, as it does for videos that have no "-dv".
 */
@SuppressWarnings("unused")
public final class PhotosOriginal {
    private PhotosOriginal() {}

    private static boolean wanted(Object size) {
        return size instanceof Enum && "REQUIRE_ORIGINAL_BYTES".equals(((Enum<?>) size).name());
    }

    /** The video's ready-made addresses, or none when the exact original is wanted. */
    public static Object addresses(Object addresses, Object size) {
        return wanted(size) ? null : addresses;
    }

    /** The video's name in Photos' file cache: originals get their own, so no other version can take their place. */
    public static String cacheName(String name, Object size) {
        return wanted(size) ? name + "-original" : name;
    }
}
