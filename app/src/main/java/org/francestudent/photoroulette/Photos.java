package org.francestudent.photoroulette;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.os.Build;
import android.util.Size;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Prepares photos. Metadata (GPS, phone model, date) never leaves the device: it could also reveal the owner. */
final class Photos {
    /** Also the largest size displayed by the game. */
    static final int MAX_SIDE = 2560;
    private static final long MAX_ORIGINAL_BYTES = 25L * 1024 * 1024;

    private Photos() {
    }

    /** Best quality that can be seen in the game: small files are kept as is, big ones become 2560 px at most. */
    static File original(File source, File directory) throws Exception {
        File untouched = source.length() <= MAX_ORIGINAL_BYTES ? withoutMetadata(source, directory) : null;
        if (untouched != null && untouched.length() <= 1024 * 1024) return untouched;
        File encoded = encode(decode(source, MAX_SIDE), 90, directory);
        if (untouched == null) return encoded;
        boolean keep = untouched.length() <= encoded.length();
        (keep ? encoded : untouched).delete();
        return keep ? untouched : encoded;
    }

    /** Same compressed pixels, or null when the format is not supported. */
    private static File withoutMetadata(File source, File directory) throws Exception {
        byte[] data = Files.readAllBytes(source.toPath());
        byte[] clean = null;
        try {
            if (isJpeg(data)) clean = cleanJpeg(data, orientation(source));
            else if (isPng(data)) clean = cleanPng(data);
        } catch (IndexOutOfBoundsException damaged) {
            return null;
        }
        if (clean == null) return null;
        File result = File.createTempFile("photo", isPng(data) ? ".png" : ".jpg", directory);
        try (OutputStream output = new FileOutputStream(result)) {
            output.write(clean);
        }
        return result;
    }

    /** Lighter version for slow connections. */
    static File light(File source, File directory) throws Exception {
        return encode(decode(source, 1920), 82, directory);
    }

    static File encode(Bitmap bitmap, int quality, File directory) throws Exception {
        File result = File.createTempFile("photo", ".jpg", directory);
        try (OutputStream output = new FileOutputStream(result)) {
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output);
        }
        return result;
    }

    /**
     * maxSide is the long side of a usual 4:3 photo. Long screenshots get the same number of pixels,
     * otherwise their width, and therefore their text, would become unreadable.
     */
    private static float scale(int width, int height, int maxSide) {
        double pixels = Math.sqrt(maxSide * (maxSide * 0.75) / ((double) width * height));
        return (float) Math.min(pixels, maxSide * 2.5 / Math.max(width, height));
    }

    /** Decodes upright, within the limit above. */
    static Bitmap decode(File file, int maxSide) throws Exception {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file), (decoder, info, source) -> {
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
                Size size = info.getSize();
                float scale = scale(size.getWidth(), size.getHeight(), maxSide);
                if (scale < 1) {
                    decoder.setTargetSize(Math.max(1, Math.round(size.getWidth() * scale)),
                            Math.max(1, Math.round(size.getHeight() * scale)));
                }
            });
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / (options.inSampleSize * 2) >= maxSide) {
            options.inSampleSize *= 2;
        }
        Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
        if (bitmap == null) throw new Exception("photo illisible");
        Matrix matrix = new Matrix();
        float scale = scale(bitmap.getWidth(), bitmap.getHeight(), maxSide);
        if (scale < 1) matrix.postScale(scale, scale);
        int orientation = orientation(file);
        if (orientation == ExifInterface.ORIENTATION_ROTATE_90) matrix.postRotate(90);
        if (orientation == ExifInterface.ORIENTATION_ROTATE_180) matrix.postRotate(180);
        if (orientation == ExifInterface.ORIENTATION_ROTATE_270) matrix.postRotate(270);
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
    }

    static Bitmap square(Bitmap bitmap, int side) {
        int crop = Math.min(bitmap.getWidth(), bitmap.getHeight());
        // Portraits usually have the face in the upper part.
        int top = (bitmap.getHeight() - crop) / 3;
        Bitmap square = Bitmap.createBitmap(bitmap, (bitmap.getWidth() - crop) / 2, top, crop, crop);
        return Bitmap.createScaledBitmap(square, side, side, true);
    }

    private static int orientation(File file) throws Exception {
        return new ExifInterface(file.getPath())
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
    }

    private static boolean isJpeg(byte[] data) {
        return data.length > 4 && at(data, 0) == 0xFF && at(data, 1) == 0xD8;
    }

    private static boolean isPng(byte[] data) {
        return data.length > 8 && at(data, 0) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G';
    }

    private static int at(byte[] data, int index) {
        return data[index] & 0xFF;
    }

    /**
     * Copies the compressed image as is, keeping only the color profile and the orientation.
     * Stops at the end of the main image: phones may append a video or other pictures after it.
     */
    private static byte[] cleanJpeg(byte[] data, int orientation) {
        ByteArrayOutputStream output = new ByteArrayOutputStream(data.length);
        output.write(data, 0, 2);
        if (orientation > 1 && orientation <= 8) {
            byte[] exif = {(byte) 0xFF, (byte) 0xE1, 0, 34, 'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8,
                0, 1, 1, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0, 0, 0, 0, 0};
            output.write(exif, 0, exif.length);
        }
        int i = 2;
        while (true) {
            if (at(data, i) != 0xFF) return null;
            int marker = at(data, i + 1);
            if (marker == 0xFF) {
                i++;
                continue;
            }
            if (marker == 0xD9) {
                output.write(data, i, 2);
                return output.toByteArray();
            }
            int end = i + 2 + (at(data, i + 2) << 8) + at(data, i + 3);
            boolean metadata = marker == 0xFE || (marker >= 0xE0 && marker <= 0xEF);
            boolean needed = marker == 0xE0 || marker == 0xEE
                    || (marker == 0xE2 && new String(data, i + 4, 11, StandardCharsets.US_ASCII).equals("ICC_PROFILE"));
            if (!metadata || needed) output.write(data, i, end - i);
            i = end;
            if (marker == 0xDA) {
                int start = i;
                while (at(data, i) != 0xFF || at(data, i + 1) == 0 || (at(data, i + 1) >= 0xD0 && at(data, i + 1) <= 0xD7)) i++;
                output.write(data, start, i - start);
            }
        }
    }

    /** Keeps the chunks needed to draw the picture, drops texts, dates and Exif. */
    private static byte[] cleanPng(byte[] data) {
        ByteArrayOutputStream output = new ByteArrayOutputStream(data.length);
        output.write(data, 0, 8);
        int i = 8;
        while (true) {
            int length = at(data, i) << 24 | at(data, i + 1) << 16 | at(data, i + 2) << 8 | at(data, i + 3);
            if (length < 0) return null;
            String type = new String(data, i + 4, 4, StandardCharsets.US_ASCII);
            if (Character.isUpperCase(type.charAt(0)) || "tRNS gAMA cHRM sRGB iCCP".contains(type)) {
                output.write(data, i, length + 12);
            }
            if ("IEND".equals(type)) return output.toByteArray();
            i += length + 12;
        }
    }
}
