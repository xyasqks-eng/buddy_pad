package app.buddy.assistant;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class DocumentPreviewTest {
    public static void main(String[] args) throws Exception {
        checksSlideOrderAndInheritedPosition();
        checksWordContentAndEscaping();
        checksOnlyEmbeddedImagesAreOpened();
        rejectsDocumentTypeDeclarations();
        checksPanelWidth();
        System.out.println("5 document preview tests passed");
    }

    private static void checksSlideOrderAndInheritedPosition() throws Exception {
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("ppt/presentation.xml", "<p:presentation xmlns:p='p' xmlns:r='http://schemas.openxmlformats.org/officeDocument/2006/relationships'>"
                + "<p:sldIdLst><p:sldId r:id='r2'/><p:sldId r:id='r1'/></p:sldIdLst>"
                + "<p:sldSz cx='12000000' cy='6000000'/></p:presentation>");
        parts.put("ppt/_rels/presentation.xml.rels", rels(
                rel("r1", "slides/slide1.xml", "slide") + rel("r2", "slides/slide2.xml", "slide")));
        parts.put("ppt/slides/slide1.xml", slide("First"));
        parts.put("ppt/slides/slide2.xml", slide("第二页"));
        parts.put("ppt/slides/_rels/slide2.xml.rels", rels(rel("layout", "../slideLayouts/slideLayout1.xml", "slideLayout")));
        parts.put("ppt/slideLayouts/slideLayout1.xml", "<p:sldLayout xmlns:p='p' xmlns:a='a'><p:cSld><p:spTree>"
                + "<p:sp><p:nvSpPr><p:nvPr><p:ph type='title'/></p:nvPr></p:nvSpPr>"
                + "<p:spPr><a:xfrm><a:off x='1200000' y='600000'/><a:ext cx='10000000' cy='1200000'/></a:xfrm></p:spPr>"
                + "</p:sp></p:spTree></p:cSld></p:sldLayout>");
        File fixture = zip(parts);
        try {
            OfficePreview.Deck deck = OfficePreview.readDeck(fixture);
            eq(2, deck.pages.size());
            eq(12000000.0, deck.width);
            OfficePreview.Slide slide = OfficePreview.readSlide(fixture, deck, 0);
            eq("第二页", slide.text);
            eq(1200000.0, slide.shapes.get(0).x);
            eq("First", OfficePreview.readSlide(fixture, deck, 1).text);
        } finally {
            fixture.delete();
        }
    }

    private static String slide(String text) {
        return "<p:sld xmlns:p='p' xmlns:a='a'><p:cSld><p:spTree><p:sp><p:nvSpPr><p:nvPr>"
                + "<p:ph type='title'/></p:nvPr></p:nvSpPr><p:txBody><a:p><a:r><a:t>"
                + text + "</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>";
    }

    private static void checksWordContentAndEscaping() throws Exception {
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("word/document.xml", "<w:document xmlns:w='w'><w:body><w:p><w:pPr><w:pStyle w:val='Heading1'/></w:pPr>"
                + "<w:r><w:rPr><w:b/></w:rPr><w:t>公式 &lt;A&gt;</w:t></w:r></w:p>"
                + "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>表格</w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:body></w:document>");
        File fixture = zip(parts);
        try {
            OfficePreview.Word doc = OfficePreview.readWord(fixture);
            check(doc.html.contains("<h1><strong>公式 &lt;A&gt;</strong></h1>"), doc.html);
            check(doc.html.contains("<table><tr><td><p>表格</p></td></tr></table>"), doc.html);
        } finally {
            fixture.delete();
        }
    }

    private static void checksOnlyEmbeddedImagesAreOpened() throws Exception {
        Map<String, String> parts = new LinkedHashMap<>();
        parts.put("word/document.xml", "<w:document xmlns:w='w' xmlns:a='a' xmlns:r='r'><w:body><w:p><w:r>"
                + "<w:drawing><a:blip r:embed='external'/></w:drawing>"
                + "<w:drawing><a:blip r:embed='local'/></w:drawing></w:r></w:p></w:body></w:document>");
        parts.put("word/_rels/document.xml.rels", rels(
                "<Relationship Id='external' Type='image' TargetMode='External' Target='media/same.png'/>"
                        + rel("local", "media/same.png", "image")));
        parts.put("word/media/same.png", "local-content");
        File fixture = zip(parts);
        try {
            OfficePreview.Word doc = OfficePreview.readWord(fixture);
            eq(1, doc.html.split("<img ", -1).length - 1);
            check(doc.html.contains("data:image/png;base64,bG9jYWwtY29udGVudA=="), doc.html);
        } finally {
            fixture.delete();
        }
    }

    private static void rejectsDocumentTypeDeclarations() throws Exception {
        for (String charset : new String[]{"UTF-8", "UTF-16"}) {
            String xml = "<!DOCTYPE d [<!ENTITY x SYSTEM 'file:///dev/null'>]><w:document xmlns:w='w'><w:body>&x;</w:body></w:document>";
            File fixture = File.createTempFile("office-preview-entity", ".zip");
            try {
                try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(fixture))) {
                    out.putNextEntry(new ZipEntry("word/document.xml"));
                    out.write(xml.getBytes(charset));
                }
                try {
                    OfficePreview.readWord(fixture);
                    throw new AssertionError("Document type declaration accepted for " + charset);
                } catch (IOException expected) {
                    check(expected.getMessage().contains("DOCTYPE"), expected.toString());
                }
            } finally {
                fixture.delete();
            }
        }
    }

    private static void checksPanelWidth() {
        eq(0, DocumentPaneWidth.resolve(639, 290, 350, 500));
        eq(290, DocumentPaneWidth.resolve(800, 290, 350, 90));
        eq(450, DocumentPaneWidth.resolve(800, 290, 350, 900));
        eq(387, DocumentPaneWidth.resolve(800, 290, 350, 387));
    }

    private static String rels(String links) {
        return "<Relationships xmlns='http://schemas.openxmlformats.org/package/2006/relationships'>"
                + links + "</Relationships>";
    }

    private static String rel(String id, String target, String type) {
        return "<Relationship Id='" + id + "' Target='" + target
                + "' Type='http://schemas.openxmlformats.org/officeDocument/2006/relationships/" + type + "'/>";
    }

    private static File zip(Map<String, String> parts) throws IOException {
        File file = File.createTempFile("office-preview-test", ".zip");
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(file))) {
            for (Map.Entry<String, String> part : parts.entrySet()) {
                out.putNextEntry(new ZipEntry(part.getKey()));
                out.write(part.getValue().getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return file;
    }

    private static void eq(Object want, Object got) {
        check(want.equals(got), "Expected " + want + ", got " + got);
    }

    private static void check(boolean passed, String detail) {
        if (!passed) throw new AssertionError(detail);
    }
}
