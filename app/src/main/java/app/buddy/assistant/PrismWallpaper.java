package app.buddy.assistant;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Build;
import android.view.View;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Custom static chat wallpaper manager inspired by RMvdesi/obsidian-prism (Wallpaper Beta).
 * Downsamples safely on import (<= 1600px) and supports blur + scrim opacity without hurting readability.
 */
final class PrismWallpaper {
    private static final String FILE_NAME = "prism_wallpaper.jpg";
    private static int cachedRev = -1;
    private static Bitmap cachedBitmap;

    private PrismWallpaper() {
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), FILE_NAME);
    }

    static boolean hasWallpaper(Context c) {
        if (c == null) return false;
        File f = file(c);
        return f.exists() && f.length() > 0;
    }

    static synchronized boolean saveFromUri(Context c, Uri uri) {
        if (c == null || uri == null) return false;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = c.getContentResolver().openInputStream(uri)) {
                if (in == null) return false;
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;

            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (maxDim / sample > 1600) sample *= 2;

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bmp;
            try (InputStream in = c.getContentResolver().openInputStream(uri)) {
                if (in == null) return false;
                bmp = BitmapFactory.decodeStream(in, null, opts);
            }
            if (bmp == null) return false;

            File out = file(c);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, fos);
            }
            bmp.recycle();
            cachedBitmap = null;
            cachedRev = -1;
            Prefs.bumpPrismWallpaperRev(c);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    static synchronized void clear(Context c) {
        if (c == null) return;
        File f = file(c);
        if (f.exists()) //noinspection ResultOfMethodCallIgnored
            f.delete();
        cachedBitmap = null;
        cachedRev = -1;
        Prefs.bumpPrismWallpaperRev(c);
    }

    static synchronized Bitmap load(Context c) {
        if (!hasWallpaper(c)) return null;
        int rev = Prefs.prismWallpaperRev(c);
        if (cachedBitmap != null && !cachedBitmap.isRecycled() && cachedRev == rev) {
            return cachedBitmap;
        }
        try {
            Bitmap bmp = BitmapFactory.decodeFile(file(c).getAbsolutePath());
            if (bmp != null) {
                cachedBitmap = bmp;
                cachedRev = rev;
            }
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    static void applyTo(Context c, ImageView bgView, View scrimView) {
        if (c == null || bgView == null || scrimView == null) return;
        if (!Prefs.prismEnabled(c) || !hasWallpaper(c)) {
            bgView.setImageDrawable(null);
            if (Build.VERSION.SDK_INT >= 31) bgView.setRenderEffect(null);
            bgView.setVisibility(View.GONE);
            scrimView.setVisibility(View.GONE);
            return;
        }
        try {
            Bitmap bmp = load(c);
            if (bmp == null) {
                bgView.setImageDrawable(null);
                if (Build.VERSION.SDK_INT >= 31) bgView.setRenderEffect(null);
                bgView.setVisibility(View.GONE);
                scrimView.setVisibility(View.GONE);
                return;
            }

            String blur = Prefs.prismWallpaperBlur(c);
            bgView.setScaleType(ImageView.ScaleType.CENTER_CROP);
            if (Build.VERSION.SDK_INT >= 31) {
                bgView.setImageBitmap(bmp);
                if ("none".equals(blur)) {
                    bgView.setRenderEffect(null);
                } else {
                    float r = "frosted".equals(blur) ? 28f : 12f;
                    bgView.setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP));
                }
            } else {
                if ("none".equals(blur)) {
                    bgView.setImageBitmap(bmp);
                } else {
                    int div = "frosted".equals(blur) ? 12 : 6;
                    int sw = Math.max(16, bmp.getWidth() / div);
                    int sh = Math.max(16, bmp.getHeight() / div);
                    Bitmap tiny = Bitmap.createScaledBitmap(bmp, sw, sh, true);
                    Bitmap blurred = Bitmap.createScaledBitmap(tiny, Math.max(sw * 2, 128), Math.max(sh * 2, 128), true);
                    if (tiny != blurred) tiny.recycle();
                    bgView.setImageBitmap(blurred);
                }
            }
            bgView.setVisibility(View.VISIBLE);

            String scrim = Prefs.prismWallpaperScrim(c);
            int alpha = "light".equals(scrim) ? 0x8C : ("deep".equals(scrim) ? 0xD8 : 0xB8);
            scrimView.setBackgroundColor(Theme.withAlpha(Ui.BG, alpha));
            scrimView.setVisibility(View.VISIBLE);
        } catch (Throwable t) {
            bgView.setImageDrawable(null);
            if (Build.VERSION.SDK_INT >= 31) bgView.setRenderEffect(null);
            bgView.setVisibility(View.GONE);
            scrimView.setVisibility(View.GONE);
        }
    }
}
