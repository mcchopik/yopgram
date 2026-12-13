package org.telegram.utils.recorder.round;

import android.media.MediaMetadataRetriever;

import com.exteragram.messenger.utils.system.SystemUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.VideoEditedInfo;
import org.telegram.messenger.YopgramConfig;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Finalize all parts before handing any to the normal Telegram send queue. */
public final class YopgramRounds {
    private static final long MAX_BYTES = 10L * 1024 * 1024;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "yopgram-rounds"));

    private YopgramRounds() {}

    public static boolean enabled() {
        return YopgramConfig.isEnabled(YopgramConfig.Option.LONG_ROUNDS);
    }

    public static void prepare(String path, VideoEditedInfo info, Utilities.Callback<ArrayList<VideoEditedInfo>> callback) {
        worker.execute(() -> {
            ArrayList<VideoEditedInfo> parts = new ArrayList<>();
            try {
                File source = new File(path);
                long duration = durationMs(source);
                long limit = SystemUtils.getRoundVideoPartDurationMs();
                // Legacy trim times have already been converted to microseconds by InstantCameraView.
                // The session recorder delivers a final, already-trimmed file with both times unset.
                long start = Math.max(0, info.startTime / 1000);
                long end = info.endTime < 0 ? duration : Math.min(duration, info.endTime / 1000);
                if (end <= start || duration > 305_000) throw new IOException("Invalid recording duration");
                if (duration <= limit && source.length() <= MAX_BYTES) {
                    info.estimatedDuration = end - start;
                    info.estimatedSize = source.length();
                    parts.add(info);
                } else {
                    long target = limit - 300;
                    int count = (int) ((end - start + target - 1) / target);
                    for (int i = 0; i < count; i++) {
                        writePart(source, info, start + (end - start) * i / count,
                                start + (end - start) * (i + 1) / count, limit, parts);
                    }
                }
                AndroidUtilities.runOnUIThread(() -> callback.run(parts));
            } catch (Exception e) {
                FileLog.e(e);
                discard(parts, path);
                AndroidUtilities.runOnUIThread(() -> callback.run(null));
            }
        });
    }

    public static void discard(ArrayList<VideoEditedInfo> parts, String original) {
        for (VideoEditedInfo part : parts) {
            if (part.originalPath != null && !part.originalPath.equals(original)) new File(part.originalPath).delete();
        }
    }

    private static long durationMs(File source) throws Exception {
        MediaMetadataRetriever metadata = new MediaMetadataRetriever();
        try {
            metadata.setDataSource(source.getAbsolutePath());
            return Long.parseLong(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
        } finally {
            metadata.release();
        }
    }

    private static void writePart(File source, VideoEditedInfo info, long start, long end, long limit,
                                  ArrayList<VideoEditedInfo> parts) throws IOException {
        int size = info.resultWidth > 0 ? info.resultWidth : SystemUtils.getRoundVideoResolution();
        int fps = info.framerate > 0 ? info.framerate : 30;
        File output = File.createTempFile("round_", ".mp4", source.getParentFile());
        RoundVideoMp4Writer writer = new RoundVideoMp4Writer(output, size, !info.muted, new RoundVideoDiagnostics(), bytes -> {});
        boolean keep = false;
        try {
            RoundVideoRemuxer.copyRange(source, writer, start, end, !info.muted,
                    new RoundVideoRemuxer.EncoderConfig(size, SystemUtils.getRoundVideoBitrate() * 1024, fps));
            writer.finish();
            long duration = writer.getDurationMs();
            if (duration <= 0 || output.length() == 0) throw new IOException("Empty round video");
            if (duration <= limit && output.length() <= MAX_BYTES) {
                VideoEditedInfo part = new VideoEditedInfo();
                part.startTime = part.endTime = -1;
                part.roundVideo = true;
                part.muted = info.muted;
                part.framerate = fps;
                part.estimatedDuration = duration;
                part.estimatedSize = output.length();
                part.resultWidth = part.originalWidth = size;
                part.resultHeight = part.originalHeight = size;
                part.originalPath = output.getAbsolutePath();
                parts.add(part);
                keep = true;
                return;
            }
        } finally {
            if (!keep) {
                try { writer.closeForReplacement(); } catch (IOException ignored) {}
                output.delete();
            }
        }
        if (end - start < 2000) throw new IOException("Round video exceeds part limit");
        long middle = (start + end) / 2;
        writePart(source, info, start, middle, limit, parts);
        writePart(source, info, middle, end, limit, parts);
    }
}
