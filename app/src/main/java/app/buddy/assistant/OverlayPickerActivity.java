package app.buddy.assistant;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Translucent trampoline Activity so the floating Buddy Pad input box can pick images/files via Android's
 * document picker without pulling the full-screen Buddy app over the user's video or PDF.
 */
public final class OverlayPickerActivity extends Activity {
    interface Callback {
        void onPicked(List<String> attachmentIds);
    }

    private static final int REQ_PICK = 9401;
    private static volatile Callback pendingCallback;

    static void launch(Context c, Callback cb) {
        pendingCallback = cb;
        Intent i = new Intent(c, OverlayPickerActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        c.startActivity(i);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(intent, REQ_PICK);
        } catch (Exception e) {
            Toast.makeText(this, String.valueOf(e.getMessage()), Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        final Callback cb = pendingCallback;
        pendingCallback = null;
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null || cb == null) {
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
            });
        }, "overlay-pick").start();
        finish();
        overridePendingTransition(0, 0);
    }
}
