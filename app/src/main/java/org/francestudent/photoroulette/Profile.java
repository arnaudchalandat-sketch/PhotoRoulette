package org.francestudent.photoroulette;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

/** Optional nickname and avatar kept on this device. */
final class Profile {
    static final String IMAGE = "image";

    private final SharedPreferences prefs;
    private final File image;

    Profile(Context context) {
        prefs = context.getSharedPreferences("profile", Context.MODE_PRIVATE);
        image = new File(context.getFilesDir(), "avatar.jpg");
    }

    boolean exists() {
        return !nickname().isEmpty();
    }

    String nickname() {
        return prefs.getString("nickname", "");
    }

    /** "monster:N" or IMAGE. */
    String avatar() {
        return prefs.getString("avatar", "monster:0");
    }

    File imageFile() {
        return image;
    }

    Bitmap image() {
        return image.exists() ? BitmapFactory.decodeFile(image.getPath()) : null;
    }

    /** The bitmap is only given when a new picture was imported. */
    void save(String nickname, String avatar, Bitmap bitmap) throws Exception {
        if (IMAGE.equals(avatar) && bitmap != null) {
            try (OutputStream output = new FileOutputStream(image)) {
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, output);
            }
        }
        if (!IMAGE.equals(avatar)) image.delete();
        prefs.edit().putString("nickname", nickname).putString("avatar", avatar).apply();
    }

    void clear() {
        prefs.edit().clear().apply();
        image.delete();
    }
}
