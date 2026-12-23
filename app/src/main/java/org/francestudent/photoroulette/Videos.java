package org.francestudent.photoroulette;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.view.Surface;

import java.io.File;
import java.nio.ByteBuffer;

/** Prepares videos: 15 seconds at most, light enough for the server, without place, phone model or date. */
final class Videos {
    static final long MAX_SOURCE_BYTES = 200_000_000L;
    static final long MAX_SOURCE_MS = 60_000;
    private static final long MAX_US = 15_000_000;
    /** Below the limit of the server once encrypted. */
    private static final long TARGET_BYTES = 7_500_000;
    private static final int MAX_PIXELS = 2560 * 1440;
    private static final long TIME_LIMIT_MS = 90_000;

    private Videos() {
    }

    /** Checked before the game starts: a video that cannot be converted is not offered. */
    static boolean usable(Context context, Uri uri) {
        MediaExtractor extractor = new MediaExtractor();
        try (AssetFileDescriptor file = context.getContentResolver().openAssetFileDescriptor(uri, "r")) {
            if (file == null || file.getLength() > MAX_SOURCE_BYTES) return false;
            extractor.setDataSource(context, uri, null);
            int track = track(extractor, "video/");
            if (track < 0) return false;
            MediaFormat format = extractor.getTrackFormat(track);
            int transfer = format.containsKey(MediaFormat.KEY_COLOR_TRANSFER) ? format.getInteger(MediaFormat.KEY_COLOR_TRANSFER) : 0;
            boolean hdr = transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084;
            return !hdr && format.getInteger(MediaFormat.KEY_WIDTH) * format.getInteger(MediaFormat.KEY_HEIGHT) <= MAX_PIXELS;
        } catch (Exception unreadable) {
            return false;
        } finally {
            extractor.release();
        }
    }

    private static int track(MediaExtractor extractor, String type) {
        for (int i = 0; i < extractor.getTrackCount(); i++) {
            String mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(type) && (type.equals("video/") || mime.equals("audio/mp4a-latm"))) return i;
        }
        return -1;
    }

    static File prepare(File source, File directory) throws Exception {
        File result = File.createTempFile("video", ".mp4", directory);
        boolean done = false;
        try {
            if (!copy(source, result) || result.length() > TARGET_BYTES) compress(source, result);
            if (result.length() > TARGET_BYTES) throw new Exception("video too large");
            done = true;
            return result;
        } finally {
            if (!done) result.delete();
        }
    }

    private static MediaMuxer muxer(File result, MediaFormat video) throws Exception {
        MediaMuxer muxer = new MediaMuxer(result.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        if (video.containsKey(MediaFormat.KEY_ROTATION)) muxer.setOrientationHint(video.getInteger(MediaFormat.KEY_ROTATION));
        return muxer;
    }

    private static long duration(MediaFormat format) {
        return format.containsKey(MediaFormat.KEY_DURATION) ? format.getLong(MediaFormat.KEY_DURATION) : MAX_US;
    }

    /** Same compressed pictures in a new file. False when the video must be converted. */
    private static boolean copy(File source, File result) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        MediaMuxer muxer = null;
        try {
            extractor.setDataSource(source.getPath());
            int video = track(extractor, "video/");
            if (video < 0) throw new Exception("no video");
            MediaFormat format = extractor.getTrackFormat(video);
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (source.length() > TARGET_BYTES * 2 || duration(format) > MAX_US || !"video/avc".equals(mime)) return false;
            muxer = muxer(result, format);
            int target = muxer.addTrack(format);
            int audio = track(extractor, "audio/");
            int audioTarget = audio < 0 ? -1 : muxer.addTrack(extractor.getTrackFormat(audio));
            muxer.start();
            write(extractor, video, muxer, target);
            if (audio >= 0) write(extractor, audio, muxer, audioTarget);
            muxer.stop();
            return true;
        } finally {
            extractor.release();
            if (muxer != null) muxer.release();
        }
    }

    private static void write(MediaExtractor extractor, int track, MediaMuxer muxer, int target) {
        extractor.selectTrack(track);
        extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
        ByteBuffer buffer = ByteBuffer.allocateDirect(4 * 1024 * 1024);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        for (int size = extractor.readSampleData(buffer, 0); size >= 0; size = extractor.readSampleData(buffer, 0)) {
            if (extractor.getSampleTime() > MAX_US) break;
            boolean key = (extractor.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0;
            info.set(0, size, extractor.getSampleTime(), key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
            muxer.writeSampleData(target, buffer, info);
            extractor.advance();
        }
        extractor.unselectTrack(track);
    }

    /** The decoder draws straight into the encoder. The sound is copied as is. */
    private static void compress(File source, File result) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec decoder = null;
        MediaCodec encoder = null;
        MediaMuxer muxer = null;
        Surface surface = null;
        long limit = System.currentTimeMillis() + TIME_LIMIT_MS;
        try {
            extractor.setDataSource(source.getPath());
            int video = track(extractor, "video/");
            if (video < 0) throw new Exception("no video");
            int audio = track(extractor, "audio/");
            MediaFormat input = extractor.getTrackFormat(video);
            double seconds = Math.max(1, Math.min(MAX_US, duration(input)) / 1e6);
            int bitrate = (int) Math.min(5_000_000, TARGET_BYTES * 8 * 0.82 / seconds - 200_000);
            MediaFormat output = MediaFormat.createVideoFormat("video/avc", input.getInteger(MediaFormat.KEY_WIDTH) & ~1,
                    input.getInteger(MediaFormat.KEY_HEIGHT) & ~1);
            output.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            output.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
            output.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
            output.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            encoder = MediaCodec.createEncoderByType("video/avc");
            encoder.configure(output, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface = encoder.createInputSurface();
            encoder.start();
            decoder = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME));
            // The rotation is written in the new file instead of being applied.
            MediaFormat upright = extractor.getTrackFormat(video);
            upright.setInteger(MediaFormat.KEY_ROTATION, 0);
            decoder.configure(upright, surface, null, 0);
            decoder.start();
            muxer = muxer(result, input);
            extractor.selectTrack(video);

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean read = false;
            boolean decoded = false;
            int target = -1;
            int audioTarget = -1;
            while (true) {
                if (System.currentTimeMillis() > limit) throw new Exception("video too slow to convert");
                if (!read) {
                    int index = decoder.dequeueInputBuffer(5000);
                    if (index >= 0) {
                        int size = extractor.readSampleData(decoder.getInputBuffer(index), 0);
                        if (size < 0 || extractor.getSampleTime() > MAX_US) {
                            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            read = true;
                        } else {
                            decoder.queueInputBuffer(index, 0, size, extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                if (!decoded) {
                    int index = decoder.dequeueOutputBuffer(info, 5000);
                    if (index >= 0) {
                        decoded = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        decoder.releaseOutputBuffer(index, info.size > 0);
                        if (decoded) encoder.signalEndOfInputStream();
                    }
                }
                int index = encoder.dequeueOutputBuffer(info, 5000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    target = muxer.addTrack(encoder.getOutputFormat());
                    if (audio >= 0) audioTarget = muxer.addTrack(extractor.getTrackFormat(audio));
                    muxer.start();
                } else if (index >= 0) {
                    boolean config = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    if (info.size > 0 && !config) muxer.writeSampleData(target, encoder.getOutputBuffer(index), info);
                    encoder.releaseOutputBuffer(index, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
            if (target < 0) throw new Exception("empty video");
            extractor.unselectTrack(video);
            if (audio >= 0) write(extractor, audio, muxer, audioTarget);
            muxer.stop();
        } finally {
            extractor.release();
            if (decoder != null) decoder.release();
            if (encoder != null) encoder.release();
            if (surface != null) surface.release();
            if (muxer != null) muxer.release();
        }
    }
}
