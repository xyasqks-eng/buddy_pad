package app.buddy.assistant;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Translucent ephemeral trampoline Activity so the floating Buddy Pad overlay can pick photos (via Android's
 * compact Photo Picker bottom sheet on API 33+) or files (via ACTION_OPEN_DOCUMENT) in its own isolated task
 * without pulling Buddy's full-screen main app over the user's video or PDF.
 */
public final class OverlayPickerActivity extends Activity {
    interface Callback {
        void onPicked(List<String> attachmentIds);
    }

    static final int MODE_FILE = 0;
    static final int MODE_PHOTO = 1;

    private static final String EXTRA_MODE = "mode";
    private static final int REQ_PICK = 9401;
    private static volatile Callback pendingPicked;
    private static volatile Runnable pendingDone;
    private boolean doneNotified;

    static void launch(Context c, Callback onPicked) {
        launch(c, MODE_FILE, onPicked, null);
    }

    static void launch(Context c, int mode, Callback onPicked, Runnable onDone) {
        pendingPicked = onPicked;
        pendingDone = onDone;
        Intent i = new Intent(c, OverlayPickerActivity.class);
        i.putExtra(EXTRA_MODE, mode);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        c.startActivity(i);
    }

    private void notifyDone() {
        if (doneNotified) return;
        doneNotified = true;
        final Runnable done = pendingDone;
        pendingDone = null;
        if (done != null) new Handler(Looper.getMainLooper()).post(done);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        int mode = getIntent().getIntExtra(EXTRA_MODE, MODE_FILE);
        Intent intent;
        if (mode == MODE_PHOTO) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent = new Intent(MediaStore.ACTION_PICK_IMAGES);
                intent.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 10);
            } else {
                intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("image/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            }
        } else {
            intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }
        try {
            startActivityForResult(intent, REQ_PICK);
        } catch (Exception e) {
            if (mode == MODE_PHOTO) {
                // Fallback to document picker if Photo Picker isn't available on this ROM
                try {
                    Intent fb = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    fb.addCategory(Intent.CATEGORY_OPENABLE);
                    fb.setType("image/*");
                    fb.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    startActivityForResult(fb, REQ_PICK);
                    return;
                } catch (Exception ignored) {
                }
            }
            Toast.makeText(this, String.valueOf(e.getMessage()), Toast.LENGTH_SHORT).show();
            pendingPicked = null;
            notifyDone();
            finish();
            overridePendingTransition(0, 0);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        final Callback cb = pendingPicked;
        pendingPicked = null;
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null || cb == null) {
            notifyDone();
            finish();
            overridePendingTransition(0, 0);
            return;
        }
        final List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) uris.add(u);
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) {
            notifyDone();
            finish();
            overridePendingTransition(0, 0);
            return;
        }
        final Context app = getApplicationContext();
        new Thread(() -> {
            List<String> ids = new ArrayList<>();
            String err = null;
            for (Uri u : uris) {
                try {
                    ids.add(Attachments.importUri(app, u));
                } catch (Exception e) {
                    err = e.getMessage();
                }
            }
            final String finalErr = err;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (finalErr != null) Toast.makeText(app, finalErr, Toast.LENGTH_SHORT).show();
                if (!ids.isEmpty()) cb.onPicked(ids);
                notifyDone();
            });
        }, "overlay-pick").start();
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onDestroy() {
        if (isFinishing() && !doneNotified) {
            pendingPicked = null;
            notifyDone();
        }
        super.onDestroy();
    }
}
