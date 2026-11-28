package app.buddy.assistant;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class ReplyExport {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    private ReplyExport() {}

    static void markdown(Context context, String title, String reply) {
        export(context, title, reply, null);
    }

    static void sharePdf(Context context, String title, String reply, Runnable beforeShare) {
        export(context, title, reply, beforeShare);
    }

    private static void export(Context context, String title, String reply, Runnable beforeShare) {
        Context app = context.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        WORK.execute(() -> {
            boolean pdf = beforeShare != null;
            String time = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(new Date());
            String name = ChatOrganization.exportName(title, time, pdf ? "pdf" : "md");
            try {
                Uri uri;
                if (pdf) {
                    File temp = File.createTempFile("buddy-reply-", ".pdf", app.getCacheDir());
                    try {
                        writePdf(temp, title, reply);
                        uri = PhoneTools.toDownloads(app, new FileInputStream(temp), name, null);
                    } finally {
                        temp.delete();
                    }
                } else {
                    uri = PhoneTools.toDownloads(app, new ByteArrayInputStream(reply.getBytes(StandardCharsets.UTF_8)), name, null);
                }
                if (uri == null) throw new java.io.IOException();
                main.post(() -> {
                    Toast.makeText(app, app.getString(R.string.chat_reply_export_saved, name), Toast.LENGTH_SHORT).show();
                    if (pdf) {
                        beforeShare.run();
                        Intent send = new Intent(Intent.ACTION_SEND).setType("application/pdf")
                                .putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        send.setClipData(ClipData.newRawUri(name, uri));
                        try {
                            app.startActivity(Intent.createChooser(send, app.getString(R.string.chat_reply_share_pdf))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (android.content.ActivityNotFoundException ignored) {
                            // The saved file can still be opened in Downloads.
                        }
                    }
                });
            } catch (Exception e) {
                main.post(() -> Toast.makeText(app, R.string.chat_reply_export_error, Toast.LENGTH_SHORT).show());
            }
        });
    }

    private static void writePdf(File file, String title, String reply) throws java.io.IOException {
        int width = 595, height = 842, margin = 40;
        String text = title.trim().isEmpty() ? reply : title.trim() + "\n\n" + reply;
        TextPaint paint = new TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        paint.setTextSize(12);
        StaticLayout layout = StaticLayout.Builder.obtain(text, 0, text.length(), paint, width - margin * 2)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(3, 1f).build();
        PdfDocument pdf = new PdfDocument();
        try {
            int page = 1;
            for (int first = 0, total = layout.getLineCount(); first < total; page++) {
                int top = layout.getLineTop(first);
                int last = first + 1;
                while (last < total && layout.getLineBottom(last) - top <= height - margin * 2) last++;
                int bottom = layout.getLineBottom(last - 1);
                PdfDocument.Page sheet = pdf.startPage(new PdfDocument.PageInfo.Builder(width, height, page).create());
                Canvas canvas = sheet.getCanvas();
                canvas.save();
                canvas.clipRect(margin, margin, width - margin, margin + bottom - top);
                canvas.translate(margin, margin - top);
                layout.draw(canvas);
                canvas.restore();
                pdf.finishPage(sheet);
                first = last;
            }
            try (FileOutputStream out = new FileOutputStream(file)) {
                pdf.writeTo(out);
            }
        } finally {
            pdf.close();
        }
    }
}
