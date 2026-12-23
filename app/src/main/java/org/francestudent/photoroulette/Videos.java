package org.francestudent.photoroulette;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;

import java.io.File;
import java.nio.ByteBuffer;

/** Prepares videos. The streams are copied into a new file, without place, phone model or original date. */
final class Videos {
    /** Slightly below the 50 MiB accepted by the server. */
    static final long MAX_BYTES = 50_000_000L;

    private Videos() {
    }

    /** Checked before the game starts: a refused video would block its owner in the lobby. */
    static boolean usable(Context context, Uri uri) {
        MediaExtractor extractor = new MediaExtractor();
        try (AssetFileDescriptor file = context.getContentResolver().openAssetFileDescriptor(uri, "r")) {
            if (file == null || file.getLength() > MAX_BYTES) return false;
            extractor.setDataSource(context, uri, null);
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                if (videoSupported(mime(extractor.getTrackFormat(i)))) return true;
            }
            return false;
        } catch (Exception unreadable) {
            return false;
        } finally {
            extractor.release();
        }
    }

    static File withoutMetadata(File source, File directory) throws Exception {
        File result = File.createTempFile("video", ".mp4", directory);
        MediaExtractor extractor = new MediaExtractor();
        MediaMuxer muxer = null;
        boolean done = false;
        try {
            extractor.setDataSource(source.getPath());
            muxer = new MediaMuxer(result.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int[] tracks = new int[extractor.getTrackCount()];
            int bufferSize = 4 * 1024 * 1024;
            boolean hasVideo = false;
            boolean hasAudio = false;
            for (int i = 0; i < tracks.length; i++) {
                tracks[i] = -1;
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = mime(format);
                boolean video = !hasVideo && videoSupported(mime);
                boolean audio = !hasAudio && audioSupported(mime);
                if (!video && !audio) continue;
                if (video && format.containsKey(MediaFormat.KEY_ROTATION)) {
                    muxer.setOrientationHint(format.getInteger(MediaFormat.KEY_ROTATION));
                }
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    bufferSize = Math.max(bufferSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
                }
                tracks[i] = muxer.addTrack(format);
                extractor.selectTrack(i);
                hasVideo |= video;
                hasAudio |= audio;
            }
            if (!hasVideo) throw new Exception("format de vidéo non pris en charge");
            muxer.start();
            ByteBuffer buffer = ByteBuffer.allocateDirect(bufferSize);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (true) {
                int size = extractor.readSampleData(buffer, 0);
                if (size < 0) break;
                boolean key = (extractor.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0;
                info.set(0, size, extractor.getSampleTime(), key ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                muxer.writeSampleData(tracks[extractor.getSampleTrackIndex()], buffer, info);
                extractor.advance();
            }
            muxer.stop();
            if (result.length() > MAX_BYTES) throw new Exception("vidéo trop lourde (50 Mo maximum)");
            done = true;
            return result;
        } finally {
            extractor.release();
            if (muxer != null) muxer.release();
            if (!done) result.delete();
        }
    }

    private static String mime(MediaFormat format) {
        String mime = format.getString(MediaFormat.KEY_MIME);
        return mime == null ? "" : mime;
    }

    private static boolean videoSupported(String mime) {
        return mime.equals("video/avc") || mime.equals("video/hevc")
                || mime.equals("video/mp4v-es") || mime.equals("video/3gpp");
    }

    private static boolean audioSupported(String mime) {
        return mime.equals("audio/mp4a-latm") || mime.equals("audio/3gpp") || mime.equals("audio/amr-wb");
    }
}
