/*
 * Copyright (C) 2026 Lokesh Sparrow
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package app.loki.extension;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;

/**
 * The recording history: one row per call, tap to play, long press to delete. Built in code because an extension
 * cannot ship layout resources. Opened from Loki Patches › Calls.
 */
public final class CallRecordingsActivity extends Activity {
    private ListView list;
    private TextView status;
    private TextView empty;
    private LinearLayout permission;
    private RecordingAdapter adapter;

    private MediaPlayer player;
    private File playing;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("Call recordings");

        int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, 0);

        status = new TextView(this);
        status.setTextSize(14);
        status.setTextColor(themeColor(android.R.attr.textColorPrimary));
        status.setPadding(0, 0, 0, dp(12));
        root.addView(status);

        permission = new LinearLayout(this);
        permission.setOrientation(LinearLayout.VERTICAL);
        permission.setPadding(0, 0, 0, dp(12));
        Button allow = new Button(this);
        allow.setText("Allow microphone access");
        allow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                CallRecorder.requestPermissions(CallRecordingsActivity.this);
            }
        });
        permission.addView(allow);
        permission.setVisibility(View.GONE);
        root.addView(permission);

        list = new ListView(this);
        adapter = new RecordingAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> play(adapter.items.get(position)));
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            confirmDelete(adapter.items.get(position));
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        empty = new TextView(this);
        empty.setText("No recordings yet.\n\nWhile \"Record calls\" is on, incoming and outgoing calls are saved "
                + "here automatically.");
        empty.setGravity(Gravity.CENTER);
        empty.setTextColor(themeColor(android.R.attr.textColorSecondary));
        empty.setPadding(pad, dp(48), pad, pad);
        empty.setVisibility(View.GONE);
        root.addView(empty, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // A call ending while this screen is open leaves the new file for the next focus.
        if (hasFocus) refresh();
    }

    @Override
    protected void onPause() {
        stopPlayback();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        stopPlayback();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == CallRecorder.REQUEST_MIC) refresh();
    }

    private void refresh() {
        if (isFinishing()) return;
        final List<File> files = CallRecorder.recordings(this);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Recording> items = new ArrayList<>();
                for (File file : files) items.add(describe(file));
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        adapter.setItems(items);
                        boolean hasFiles = !items.isEmpty();
                        list.setVisibility(hasFiles ? View.VISIBLE : View.GONE);
                        empty.setVisibility(hasFiles ? View.GONE : View.VISIBLE);
                        permission.setVisibility(CallRecorder.hasPermission(CallRecordingsActivity.this)
                                ? View.GONE : View.VISIBLE);
                        status.setText(statusText(items.size()));
                    }
                });
            }
        }, "loki-recordings").start();
    }

    private String statusText(int count) {
        if (!CallRecorder.hasPermission(this)) {
            return "Microphone access is needed before calls can be recorded. Allow it below.";
        }
        if (!CallRecorder.enabled(this)) {
            return "Record calls is off. Turn it on in Loki Patches \u203a Calls.";
        }
        String total = CallRecorder.size(folderSize());
        if (CallRecorder.isRecording()) return "Recording now. " + count + " saved \u00b7 " + total;
        return count + (count == 1 ? " recording" : " recordings") + " \u00b7 " + total;
    }

    private long folderSize() {
        long bytes = 0;
        for (File file : CallRecorder.recordings(this)) bytes += file.length();
        return bytes;
    }

    private void play(Recording recording) {
        if (playing != null && playing.equals(recording.file)) {
            stopPlayback();
            refresh();
            return;
        }
        stopPlayback();
        MediaPlayer next = new MediaPlayer();
        try {
            next.setDataSource(recording.file.getAbsolutePath());
            next.setOnCompletionListener(mp -> {
                stopPlayback();
                refresh();
            });
            next.setOnErrorListener((mp, what, extra) -> {
                LokiLog.note("call recording: player error " + what);
                stopPlayback();
                refresh();
                return true;
            });
            next.prepare();
            next.start();
            player = next;
            playing = recording.file;
            adapter.setPlaying(recording.file);
            status.setText("Playing " + recording.title);
        } catch (Throwable error) {
            try {
                next.release();
            } catch (Throwable ignored) {
                // Nothing to release.
            }
            LokiLog.note("call recording: could not play the file: " + error);
            refresh();
        }
    }

    private void stopPlayback() {
        if (player != null) {
            try {
                player.stop();
            } catch (Throwable ignored) {
                // Already stopped.
            }
            try {
                player.release();
            } catch (Throwable ignored) {
                // Already released.
            }
        }
        player = null;
        playing = null;
        if (adapter != null) adapter.setPlaying(null);
    }

    private void confirmDelete(final Recording recording) {
        new AlertDialog.Builder(this)
                .setTitle("Delete recording?")
                .setMessage(recording.title)
                .setPositiveButton("Delete", (dialog, which) -> {
                    if (playing != null && playing.equals(recording.file)) stopPlayback();
                    if (!recording.file.delete()) {
                        LokiLog.note("call recording: could not delete " + recording.file.getName());
                    }
                    refresh();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private Recording describe(File file) {
        String name = file.getName();
        String base = name.endsWith(".m4a") ? name.substring(0, name.length() - 4) : name;
        String title = base;
        String direction = "Call";
        long date = file.lastModified();

        Matcher matcher = CallRecorder.fileNamePattern().matcher(base);
        if (matcher.matches()) {
            direction = matcher.group(2);
            String who = matcher.group(3).replace('_', ' ').trim();
            title = who.isEmpty() ? "Unknown number" : who;
            try {
                Date parsed = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).parse(matcher.group(1));
                if (parsed != null) date = parsed.getTime();
            } catch (Throwable ignored) {
                // The file's own timestamp then.
            }
        }

        String when = new SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(new Date(date));
        long duration = duration(file);
        StringBuilder subtitle = new StringBuilder(direction).append(" \u00b7 ").append(when);
        if (duration > 0) subtitle.append(" \u00b7 ").append(clock(duration));
        subtitle.append(" \u00b7 ").append(CallRecorder.size(file.length()));
        return new Recording(file, title, subtitle.toString());
    }

    private static long duration(File file) {
        MediaMetadataRetriever retriever = null;
        try {
            retriever = new MediaMetadataRetriever();
            retriever.setDataSource(file.getAbsolutePath());
            String value = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            return value == null ? 0 : Long.parseLong(value);
        } catch (Throwable error) {
            return 0;
        } finally {
            if (retriever != null) {
                try {
                    retriever.release();
                } catch (Throwable ignored) {
                    // Already released.
                }
            }
        }
    }

    private static String clock(long millis) {
        long total = millis / 1000;
        long hours = total / 3600;
        long minutes = (total % 3600) / 60;
        long seconds = total % 60;
        if (hours > 0) {
            return String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.ROOT, "%d:%02d", minutes, seconds);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** A theme colour, because a TextView built in code does not always pick the dark theme's text colour. */
    private int themeColor(int attribute) {
        TypedValue value = new TypedValue();
        if (getTheme().resolveAttribute(attribute, value, true)) {
            return value.resourceId != 0 ? getColor(value.resourceId) : value.data;
        }
        return 0xFF000000;
    }

    private static final class Recording {
        final File file;
        final String title;
        final String subtitle;

        Recording(File file, String title, String subtitle) {
            this.file = file;
            this.title = title;
            this.subtitle = subtitle;
        }
    }

    private final class RecordingAdapter extends BaseAdapter {
        final List<Recording> items = new ArrayList<>();
        private File nowPlaying;

        void setItems(List<Recording> next) {
            items.clear();
            items.addAll(next);
            notifyDataSetChanged();
        }

        void setPlaying(File file) {
            nowPlaying = file;
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Recording getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convert, ViewGroup parent) {
            View row = convert;
            if (row == null) {
                row = LayoutInflater.from(CallRecordingsActivity.this)
                        .inflate(android.R.layout.simple_list_item_2, parent, false);
            }
            Recording recording = items.get(position);
            TextView title = row.findViewById(android.R.id.text1);
            TextView subtitle = row.findViewById(android.R.id.text2);
            boolean current = nowPlaying != null && nowPlaying.equals(recording.file);
            title.setText(current ? "\u25B6 " + recording.title : recording.title);
            subtitle.setText(recording.subtitle);
            return row;
        }
    }
}
