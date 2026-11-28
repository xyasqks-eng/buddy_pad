package app.buddy.assistant;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class DocumentPages {
    enum Format {
        PDF, PPTX, DOCX;

        static Format of(String name) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".pdf")) return PDF;
            if (lower.endsWith(".pptx")) return PPTX;
            if (lower.endsWith(".docx")) return DOCX;
            return null;
        }

        String mimeType() {
            switch (this) {
                case PDF: return "application/pdf";
                case PPTX: return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
                default: return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            }
        }
    }

    static final class Page {
        final Bitmap image;
        final String text;

        Page(Bitmap image, String text) {
            this.image = image;
            this.text = text;
        }
    }

    final Format format;
    final int count;
    final String html;
    private final File file;
    private final Context context;
    private final String linuxChat;
    private final OfficePreview.Deck deck;

    private DocumentPages(Format format, File file, Context context, String linuxChat,
                          int count, OfficePreview.Deck deck, String html) {
        this.format = format;
        this.file = file;
        this.context = context;
        this.linuxChat = linuxChat;
        this.count = count;
        this.deck = deck;
        this.html = html;
    }

    static DocumentPages open(Context context, File file, String linuxChat, Format format) throws IOException {
        switch (format) {
            case PPTX:
                OfficePreview.Deck deck = officeFile(context, file, linuxChat, OfficePreview::readDeck);
                return new DocumentPages(format, file, context, linuxChat, deck.pages.size(), deck, null);
            case DOCX:
                String html = officeFile(context, file, linuxChat, OfficePreview::readWord).html;
                return new DocumentPages(format, file, context, linuxChat, 0, null, html);
            default:
                try (PdfRenderer renderer = pdf(context, file, linuxChat)) {
                    if (renderer.getPageCount() < 1) throw new IOException("No PDF pages");
                    return new DocumentPages(format, file, context, linuxChat, renderer.getPageCount(), null, null);
                }
        }
    }

    Page render(int index, int longestSide) throws IOException {
        if (format == Format.PDF) {
            try (PdfRenderer renderer = pdf(context, file, linuxChat);
                 PdfRenderer.Page page = renderer.openPage(index)) {
                Bitmap image = bitmap(page.getWidth(), page.getHeight(), longestSide);
                image.eraseColor(Color.WHITE);
                page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                return new Page(image, null);
            }
        }
        OfficePreview.Slide slide = officeFile(context, file, linuxChat,
                part -> OfficePreview.readSlide(part, deck, index));
        Bitmap image = bitmap(deck.width, deck.height, longestSide);
        float scale = (float) (image.getWidth() / deck.width);
        Canvas canvas = new Canvas(image);
        canvas.drawColor(slide.background);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        drawImage(canvas, slide.backgroundImage, new RectF(0, 0, image.getWidth(), image.getHeight()), paint);
        for (OfficePreview.Shape shape : slide.shapes) drawShape(canvas, shape, scale, paint);
        return new Page(image, slide.text);
    }

    private interface OfficeReader<T> {
        T read(File file) throws IOException;
    }

    private static <T> T officeFile(Context context, File file, String linuxChat, OfficeReader<T> reader) throws IOException {
        if (linuxChat == null) return reader.read(file);
        // Use the checked open descriptor so a Linux file cannot be swapped for a link between checks.
        try (ParcelFileDescriptor fd = FilePlaces.open(context, linuxChat, file)) {
            return reader.read(new File("/proc/self/fd/" + fd.getFd()));
        }
    }

    private static PdfRenderer pdf(Context context, File file, String linuxChat) throws IOException {
        ParcelFileDescriptor fd = linuxChat == null
                ? ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                : FilePlaces.open(context, linuxChat, file);
        try {
            return new PdfRenderer(fd);
        } catch (IOException | RuntimeException e) {
            fd.close();
            throw e;
        }
    }

    private static Bitmap bitmap(double width, double height, int longest) throws IOException {
        if (width <= 0 || height <= 0) throw new IOException("Invalid page size");
        double scale = longest / Math.max(width, height);
        return Bitmap.createBitmap(Math.max(1, (int) Math.round(width * scale)),
                Math.max(1, (int) Math.round(height * scale)), Bitmap.Config.ARGB_8888);
    }

    private static void drawShape(Canvas canvas, OfficePreview.Shape shape, float scale, Paint paint) {
        float x = (float) (shape.x * scale), y = (float) (shape.y * scale);
        float w = (float) (shape.width * scale), h = (float) (shape.height * scale);
        if (!Float.isFinite(x + y + w + h) || w < 0 || h < 0) return;
        canvas.save();
        canvas.translate(x, y);
        if (shape.rotation != 0) canvas.rotate((float) shape.rotation, w / 2, h / 2);
        RectF bounds = new RectF(0, 0, w, h);
        if ("line".equals(shape.geometry)) {
            paint.setColor(shape.line);
            paint.setStrokeWidth(Math.max(1, 12700 * scale));
            canvas.drawLine(0, 0, w, h, paint);
        } else {
            if (shape.fill != 0) drawGeometry(canvas, bounds, shape.geometry, shape.fill, Paint.Style.FILL, paint);
            if (shape.line != 0) drawGeometry(canvas, bounds, shape.geometry, shape.line, Paint.Style.STROKE, paint);
            drawImage(canvas, shape.image, bounds, paint);
            drawText(canvas, shape, bounds, scale);
        }
        canvas.restore();
    }

    private static void drawGeometry(Canvas canvas, RectF bounds, String geometry, int color, Paint.Style style, Paint paint) {
        paint.setColor(color);
        paint.setStyle(style);
        paint.setStrokeWidth(1.4f);
        if ("ellipse".equals(geometry)) canvas.drawOval(bounds, paint);
        else if ("roundRect".equals(geometry)) {
            float r = Math.min(bounds.width(), bounds.height()) * 0.15f;
            canvas.drawRoundRect(bounds, r, r, paint);
        } else canvas.drawRect(bounds, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private static void drawImage(Canvas canvas, byte[] data, RectF bounds, Paint paint) {
        if (data == null || bounds.isEmpty()) return;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, options);
        int dimension = Math.max(options.outWidth, options.outHeight);
        if (dimension <= 0) return;
        float target = Math.max(64, Math.min(1800, Math.max(bounds.width(), bounds.height())));
        options.inSampleSize = 1;
        while (dimension / options.inSampleSize > target * 2) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        Bitmap image = BitmapFactory.decodeByteArray(data, 0, data.length, options);
        if (image != null) {
            try {
                paint.setAlpha(255);
                canvas.drawBitmap(image, null, bounds, paint);
            } finally {
                image.recycle(); // the destination canvas is a bitmap, so the draw has already consumed it
            }
        }
    }

    private static void drawText(Canvas canvas, OfficePreview.Shape shape, RectF bounds, float scale) {
        if (shape.paragraphs.isEmpty() || bounds.isEmpty()) return;
        float inset = shape.inset ? Math.min(bounds.width() / 10, 91440 * scale) : 0;
        int width = Math.max(1, Math.min(8000, (int) (bounds.width() - inset * 2)));
        List<StaticLayout> lines = new ArrayList<>();
        float height = 0;
        for (OfficePreview.Paragraph p : shape.paragraphs) {
            TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(p.color);
            paint.setTypeface(p.bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            paint.setTextSize(Math.max(1, Math.min(2000, p.points * 12700 * scale)));
            Layout.Alignment align = "ctr".equals(p.alignment) ? Layout.Alignment.ALIGN_CENTER
                    : "r".equals(p.alignment) ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL;
            StaticLayout layout = StaticLayout.Builder.obtain(p.text, 0, p.text.length(), paint, width)
                    .setAlignment(align).setIncludePad(false).build();
            lines.add(layout);
            height += layout.getHeight();
        }
        float top = "ctr".equals(shape.anchor) ? Math.max(0, (bounds.height() - height) / 2)
                : "b".equals(shape.anchor) ? Math.max(0, bounds.height() - height) : inset / 2;
        canvas.save();
        canvas.clipRect(bounds);
        canvas.translate(inset, top);
        for (StaticLayout layout : lines) {
            layout.draw(canvas);
            canvas.translate(0, layout.getHeight());
        }
        canvas.restore();
    }
}
