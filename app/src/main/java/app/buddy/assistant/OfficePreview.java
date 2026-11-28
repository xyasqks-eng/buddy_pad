package app.buddy.assistant;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

/** Read-only Office Open XML preview. Relationships resolve only to parts in the opened package. */
final class OfficePreview {
    private static final int XML_LIMIT = 4 * 1024 * 1024;
    private static final int IMAGE_LIMIT = 12 * 1024 * 1024;
    private static final String PRESENTATION = "ppt/presentation.xml";
    private static final String DOCUMENT = "word/document.xml";

    private OfficePreview() {}

    static final class Word {
        final String html;

        Word(String html) {
            this.html = html;
        }
    }

    static final class Deck {
        final List<String> pages;
        final double width;
        final double height;

        Deck(List<String> pages, double width, double height) {
            this.pages = pages;
            this.width = width;
            this.height = height;
        }
    }

    static final class Slide {
        final List<Shape> shapes;
        final int background;
        final byte[] backgroundImage;
        final String text;

        Slide(List<Shape> shapes, int background, byte[] backgroundImage, String text) {
            this.shapes = shapes;
            this.background = background;
            this.backgroundImage = backgroundImage;
            this.text = text;
        }
    }

    static final class Shape {
        double x, y, width, height;
        double rotation;
        int fill, line;
        String geometry = "";
        String anchor = "";
        boolean inset = true;
        byte[] image;
        final List<Paragraph> paragraphs = new ArrayList<>();
    }

    static final class Paragraph {
        final String text;
        final float points;
        final int color;
        final boolean bold;
        final String alignment;

        Paragraph(String text, float points, int color, boolean bold, String alignment) {
            this.text = text;
            this.points = points;
            this.color = color;
            this.bold = bold;
            this.alignment = alignment;
        }
    }

    private static final class Relationship {
        final String type;
        final String part;

        Relationship(String type, String part) {
            this.type = type;
            this.part = part;
        }
    }

    private static final class Package implements AutoCloseable {
        final ZipFile zip;
        int imagesRemaining = IMAGE_LIMIT;

        Package(File file) throws IOException {
            zip = new ZipFile(file);
        }

        byte[] bytes(String part, int limit) throws IOException {
            if (part == null || limit <= 0) return null;
            ZipEntry entry = zip.getEntry(part);
            if (entry == null || entry.isDirectory()) return null;
            if (entry.getSize() > limit) throw new IOException("Office part exceeds preview limit");
            try (InputStream in = zip.getInputStream(entry); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Preview cancelled");
                    if (out.size() > limit - count) throw new IOException("Office part exceeds preview limit");
                    out.write(buffer, 0, count);
                }
                return out.toByteArray();
            }
        }

        Element xml(String part) throws IOException {
            byte[] bytes = bytes(part, XML_LIMIT);
            if (bytes == null) return null;
            String xml;
            if (bytes.length > 1 && (bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xfe
                    || bytes[0] == (byte) 0xfe && bytes[1] == (byte) 0xff)) {
                xml = new String(bytes, StandardCharsets.UTF_16);
            } else if (bytes.length > 1 && bytes[0] == '<' && bytes[1] == 0) {
                xml = new String(bytes, StandardCharsets.UTF_16LE);
            } else if (bytes.length > 1 && bytes[0] == 0 && bytes[1] == '<') {
                xml = new String(bytes, StandardCharsets.UTF_16BE);
            } else {
                xml = new String(bytes, StandardCharsets.UTF_8);
                if (!xml.isEmpty() && xml.charAt(0) == '\ufeff') xml = xml.substring(1);
            }
            if (xml.contains("<!DOCTYPE")) throw new IOException("DOCTYPE is unsupported");
            try {
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                factory.setNamespaceAware(true);
                DocumentBuilder builder = factory.newDocumentBuilder();
                builder.setEntityResolver((publicId, systemId) -> { throw new SAXException("External entity"); });
                return builder.parse(new InputSource(new StringReader(xml))).getDocumentElement();
            } catch (ParserConfigurationException | SAXException ex) {
                throw new IOException("Invalid Office document part", ex);
            }
        }

        Map<String, Relationship> relationships(String part) throws IOException {
            int slash = part.lastIndexOf('/');
            String parent = part.substring(0, slash + 1);
            String filename = part.substring(slash + 1);
            Map<String, Relationship> result = new HashMap<>();
            for (Element link : children(xml(parent + "_rels/" + filename + ".rels"))) {
                if (!"Relationship".equals(local(link)) || "External".equalsIgnoreCase(attr(link, "TargetMode"))) continue;
                String target = resolve(part, attr(link, "Target"));
                if (target == null) continue;
                String type = attr(link, "Type");
                result.put(attr(link, "Id"), new Relationship(type.substring(type.lastIndexOf('/') + 1), target));
            }
            return result;
        }

        byte[] image(Map<String, Relationship> links, Element blip) throws IOException {
            Relationship ref = links.get(attr(blip, "embed"));
            if (ref == null || !"image".equals(ref.type) || imageMime(ref.part).isEmpty()) return null;
            ZipEntry entry = zip.getEntry(ref.part);
            if (entry == null || entry.getSize() > imagesRemaining) return null;
            byte[] data = bytes(ref.part, imagesRemaining);
            if (data != null) imagesRemaining -= data.length;
            return data;
        }

        @Override public void close() throws IOException {
            zip.close();
        }
    }

    static Deck readDeck(File file) throws IOException {
        try (Package pack = new Package(file)) {
            Element presentation = pack.xml(PRESENTATION);
            Element size = child(presentation, "sldSz");
            Map<String, Relationship> links = pack.relationships(PRESENTATION);
            List<String> pages = new ArrayList<>();
            for (Element id : children(child(presentation, "sldIdLst"))) {
                String link = id.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id");
                if (link.isEmpty()) link = id.getAttributeNS("http://purl.oclc.org/ooxml/officeDocument/relationships", "id");
                Relationship slide = links.get(link);
                if (slide != null && "slide".equals(slide.type)) pages.add(slide.part);
                else throw new IOException("Missing slide relationship");
            }
            if (pages.isEmpty()) throw new IOException("No presentation slides");
            return new Deck(pages, Math.max(1, number(size, "cx", 9144000)),
                    Math.max(1, number(size, "cy", 5143500)));
        }
    }

    static Slide readSlide(File file, Deck deck, int page) throws IOException {
        try (Package pack = new Package(file)) {
            String part = deck.pages.get(page);
            Element slide = pack.xml(part);
            Element content = child(slide, "cSld");
            if (content == null) throw new IOException("Missing slide content");
            Map<String, Relationship> links = pack.relationships(part);
            String layoutPart = related(links, "slideLayout");
            Element layout = pack.xml(layoutPart);
            Map<String, Relationship> layoutLinks = layoutPart == null ? new HashMap<>() : pack.relationships(layoutPart);
            String masterPart = related(layoutLinks, "slideMaster");
            Element master = pack.xml(masterPart);
            Map<String, Relationship> masterLinks = masterPart == null ? new HashMap<>() : pack.relationships(masterPart);
            String themePart = related(masterLinks, "theme");
            if (themePart == null) themePart = related(pack.relationships(PRESENTATION), "theme");
            Map<String, Integer> theme = theme(pack.xml(themePart));
            Element layoutContent = child(layout, "cSld");
            Element masterContent = child(master, "cSld");
            Element bg = child(content, "bg");
            Map<String, Relationship> bgLinks = links;
            if (bg == null) {
                bg = child(layoutContent, "bg");
                bgLinks = layoutLinks;
            }
            if (bg == null) {
                bg = child(masterContent, "bg");
                bgLinks = masterLinks;
            }
            int background = color(first(bg, "solidFill"), theme, theme.get("bg1"));
            byte[] backgroundImage = pack.image(bgLinks, first(bg, "blip"));
            List<Shape> shapes = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            if (!"0".equals(attr(slide, "showMasterSp")) && !"0".equals(attr(layout, "showMasterSp"))) {
                readShapes(pack, child(masterContent, "spTree"), masterLinks, theme, deck, null, null, true,
                        0, 0, 1, 1, 0, shapes, null);
            }
            readShapes(pack, child(layoutContent, "spTree"), layoutLinks, theme, deck, null, null, true,
                    0, 0, 1, 1, 0, shapes, null);
            readShapes(pack, child(content, "spTree"), links, theme, deck, child(layoutContent, "spTree"),
                    child(masterContent, "spTree"), false, 0, 0, 1, 1, 0, shapes, text);
            return new Slide(shapes, background, backgroundImage, text.toString().trim());
        }
    }

    private static void readShapes(Package pack, Element tree, Map<String, Relationship> links, Map<String, Integer> theme,
                                   Deck deck, Element layout, Element master, boolean decoration,
                                   double left, double top, double sx, double sy, int depth,
                                   List<Shape> shapes, StringBuilder text) throws IOException {
        if (depth > 24) return;
        int fallback = 0;
        for (Element item : children(tree)) {
            String tag = local(item);
            if ("grpSp".equals(tag)) {
                Element tf = child(child(item, "grpSpPr"), "xfrm");
                Element off = child(tf, "off"), ext = child(tf, "ext");
                Element chOff = child(tf, "chOff"), chExt = child(tf, "chExt");
                double gx = number(ext, "cx", 1) / Math.max(1, number(chExt, "cx", 1));
                double gy = number(ext, "cy", 1) / Math.max(1, number(chExt, "cy", 1));
                readShapes(pack, item, links, theme, deck, layout, master, decoration,
                        left + sx * (number(off, "x", 0) - gx * number(chOff, "x", 0)),
                        top + sy * (number(off, "y", 0) - gy * number(chOff, "y", 0)),
                        sx * gx, sy * gy, depth + 1, shapes, text);
                continue;
            }
            if (!("sp".equals(tag) || "pic".equals(tag) || "cxnSp".equals(tag) || "graphicFrame".equals(tag))) continue;
            Element placeholder = first(item, "ph");
            if (decoration && placeholder != null) continue;
            Element props = child(item, "spPr");
            Element tf = child(props, "xfrm");
            if (tf == null) tf = child(item, "xfrm");
            if (tf == null && placeholder != null) tf = inheritedTransform(placeholder, layout, master);
            Element off = child(tf, "off"), ext = child(tf, "ext");
            Shape s = new Shape();
            boolean title = attr(placeholder, "type").endsWith("itle");
            if (off == null && ext == null) {
                if (decoration) continue;
                s.x = deck.width * 0.07;
                s.y = deck.height * (title ? 0.06 : 0.22 + fallback++ * 0.14);
                s.width = deck.width * 0.86;
                s.height = deck.height * (title ? 0.15 : Math.max(0.12, 0.68 - (fallback - 1) * 0.14));
            } else {
                s.x = left + sx * number(off, "x", 0);
                s.y = top + sy * number(off, "y", 0);
                s.width = sx * number(ext, "cx", 0);
                s.height = sy * number(ext, "cy", 0);
            }
            s.rotation = number(tf, "rot", 0) / 60000.0;
            s.geometry = attr(child(props, "prstGeom"), "prst");
            s.fill = color(child(props, "solidFill"), theme, 0);
            s.line = color(child(child(props, "ln"), "solidFill"), theme, 0);
            if ("cxnSp".equals(tag)) {
                s.geometry = "line";
                if (s.line == 0) s.line = theme.get("tx1");
            }
            s.image = pack.image(links, first(item, "blip"));
            Element body = child(item, "txBody");
            s.anchor = attr(child(body, "bodyPr"), "anchor");
            s.inset = !"0".equals(attr(child(body, "bodyPr"), "lIns"));
            for (Element p : children(body)) {
                if ("p".equals(local(p))) addSlideParagraph(s, p, theme, title, text);
            }
            Element table = first(item, "tbl");
            if (table != null) {
                s.geometry = "rect";
                s.line = 0xffd0d5dc;
                for (Element tr : children(table)) {
                    if (!"tr".equals(local(tr))) continue;
                    List<String> cells = new ArrayList<>();
                    for (Element tc : children(tr)) if ("tc".equals(local(tc))) cells.add(plainText(tc, " "));
                    String line = String.join("  |  ", cells);
                    s.paragraphs.add(new Paragraph(line, 16, theme.get("tx1"), false, "l"));
                    if (text != null && !line.trim().isEmpty()) text.append(line).append('\n');
                }
            }
            shapes.add(s);
        }
    }

    private static void addSlideParagraph(Shape shape, Element p, Map<String, Integer> theme, boolean title,
                                          StringBuilder allText) {
        StringBuilder value = new StringBuilder();
        Element pPr = child(p, "pPr");
        if (child(pPr, "buChar") != null) value.append(attr(child(pPr, "buChar"), "char")).append(' ');
        if (child(pPr, "buAutoNum") != null) value.append("• ");
        Element runProps = null;
        for (Element run : children(p)) {
            if ("br".equals(local(run))) value.append('\n');
            Element t = child(run, "t");
            if (t == null) continue;
            if (runProps == null) runProps = child(run, "rPr");
            value.append(t.getTextContent());
        }
        Element defaults = child(pPr, "defRPr");
        int color = color(child(runProps, "solidFill"), theme, color(child(defaults, "solidFill"), theme, theme.get("tx1")));
        double points = number(runProps, "sz", number(defaults, "sz", title ? 3200 : 1900)) / 100;
        boolean bold = "1".equals(attr(runProps, "b")) || ("".equals(attr(runProps, "b"))
                && ("1".equals(attr(defaults, "b")) || title));
        shape.paragraphs.add(new Paragraph(value.toString(), (float) points, color, bold, attr(pPr, "algn")));
        if (allText != null && !value.toString().trim().isEmpty()) allText.append(value).append('\n');
    }

    private static Element inheritedTransform(Element ph, Element layout, Element master) {
        Element candidate = matchingPlaceholder(ph, layout);
        Element tf = child(child(candidate, "spPr"), "xfrm");
        if (tf != null) return tf;
        Element layoutPh = first(candidate, "ph");
        candidate = matchingPlaceholder(layoutPh == null ? ph : layoutPh, master);
        return child(child(candidate, "spPr"), "xfrm");
    }

    private static Element matchingPlaceholder(Element ph, Element tree) {
        String idx = attr(ph, "idx");
        String type = attr(ph, "type");
        Element sameType = null;
        for (Element candidate : children(tree)) {
            Element other = first(candidate, "ph");
            if (other == null) continue;
            if (!idx.isEmpty() && idx.equals(attr(other, "idx"))) return candidate;
            String otherType = attr(other, "type");
            if (sameType == null && (type.equals(otherType) || type.endsWith("itle") && otherType.endsWith("itle"))) {
                sameType = candidate;
            }
        }
        return sameType;
    }

    static Word readWord(File file) throws IOException {
        try (Package pack = new Package(file)) {
            Element body = child(pack.xml(DOCUMENT), "body");
            if (body == null) throw new IOException("No Word document body");
            Map<String, Relationship> links = pack.relationships(DOCUMENT);
            Map<String, Integer> headings = new HashMap<>();
            Element styles = pack.xml(related(links, "styles"));
            for (Element style : children(styles)) {
                int level = (int) number(child(child(style, "pPr"), "outlineLvl"), "val", 9);
                if (level >= 0 && level < 6) headings.put(attr(style, "styleId"), level + 1);
            }
            StringBuilder html = new StringBuilder();
            wordBlocks(pack, body, links, headings, html, 0);
            return new Word(html.toString());
        }
    }

    private static void wordBlocks(Package pack, Element parent, Map<String, Relationship> links,
                                   Map<String, Integer> headings, StringBuilder html, int depth) throws IOException {
        if (depth > 24) return;
        for (Element e : children(parent)) {
            switch (local(e)) {
                case "p":
                    Element properties = child(e, "pPr");
                    String style = attr(child(properties, "pStyle"), "val");
                    String tag = "p";
                    if (headings.containsKey(style)) tag = "h" + headings.get(style);
                    else if (style.matches("Heading[1-6]")) tag = "h" + style.charAt(style.length() - 1);
                    else if ("Title".equalsIgnoreCase(style)) tag = "h1";
                    String align = attr(child(properties, "jc"), "val");
                    html.append('<').append(tag);
                    if ("center".equals(align) || "right".equals(align)) html.append(" style='text-align:").append(align).append("'");
                    html.append('>');
                    if (child(properties, "numPr") != null) html.append("• ");
                    int before = html.length();
                    wordRuns(pack, e, links, html, depth);
                    if (html.length() == before) html.append("<br>");
                    html.append("</").append(tag).append('>');
                    break;
                case "tbl":
                    html.append("<table>");
                    for (Element row : children(e)) {
                        if (!"tr".equals(local(row))) continue;
                        html.append("<tr>");
                        for (Element cell : children(row)) {
                            if (!"tc".equals(local(cell))) continue;
                            html.append("<td>");
                            wordBlocks(pack, cell, links, headings, html, depth + 1);
                            html.append("</td>");
                        }
                        html.append("</tr>");
                    }
                    html.append("</table>");
                    break;
                case "sdt":
                    wordBlocks(pack, child(e, "sdtContent"), links, headings, html, depth + 1);
                    break;
                case "ins":
                case "customXml":
                    wordBlocks(pack, e, links, headings, html, depth + 1);
                    break;
                default:
                    break;
            }
        }
    }

    private static void wordRuns(Package pack, Element parent, Map<String, Relationship> links,
                                 StringBuilder html, int depth) throws IOException {
        if (depth > 24) return;
        for (Element e : children(parent)) {
            switch (local(e)) {
                case "r":
                    Element p = child(e, "rPr");
                    boolean bold = enabled(p, "b"), italic = enabled(p, "i"), underline = enabled(p, "u");
                    String vertical = attr(child(p, "vertAlign"), "val");
                    String script = "superscript".equals(vertical) ? "sup" : "subscript".equals(vertical) ? "sub" : null;
                    if (bold) html.append("<strong>");
                    if (italic) html.append("<em>");
                    if (underline) html.append("<u>");
                    if (script != null) html.append('<').append(script).append('>');
                    wordRuns(pack, e, links, html, depth + 1);
                    if (script != null) html.append("</").append(script).append('>');
                    if (underline) html.append("</u>");
                    if (italic) html.append("</em>");
                    if (bold) html.append("</strong>");
                    break;
                case "t": escape(html, e.getTextContent()); break;
                case "tab": html.append("&#8195;"); break;
                case "br":
                case "cr": html.append("<br>"); break;
                case "drawing":
                    Element blip = first(e, "blip");
                    byte[] data = pack.image(links, blip);
                    if (data != null) {
                        Relationship ref = links.get(attr(blip, "embed"));
                        html.append("<img alt='' src='data:").append(imageMime(ref.part)).append(";base64,")
                                .append(Base64.getEncoder().encodeToString(data)).append("'>");
                    }
                    break;
                case "hyperlink":
                case "smartTag":
                case "fldSimple":
                case "ins":
                    wordRuns(pack, e, links, html, depth + 1);
                    break;
                case "oMath":
                case "oMathPara":
                    escape(html, plainText(e, ""));
                    break;
                default: break;
            }
        }
    }

    private static boolean enabled(Element properties, String style) {
        Element setting = child(properties, style);
        String val = attr(setting, "val");
        return setting != null && !"0".equals(val) && !"false".equals(val) && !"none".equals(val);
    }

    private static void escape(StringBuilder out, String value) {
        out.append(value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"));
    }

    private static String plainText(Element node, String separator) {
        List<String> parts = new ArrayList<>();
        NodeList texts = node.getElementsByTagNameNS("*", "t");
        for (int i = 0; i < texts.getLength(); i++) parts.add(texts.item(i).getTextContent());
        return String.join(separator, parts);
    }

    private static Map<String, Integer> theme(Element root) {
        Map<String, Integer> colors = new HashMap<>();
        Element scheme = first(root, "clrScheme");
        for (Element e : children(scheme)) colors.put(local(e), color(e, colors, 0xff181a20));
        colors.put("tx1", colors.getOrDefault("dk1", 0xff181a20));
        colors.put("tx2", colors.getOrDefault("dk2", 0xff40454f));
        colors.put("bg1", colors.getOrDefault("lt1", 0xffffffff));
        colors.put("bg2", colors.getOrDefault("lt2", 0xffeeeeee));
        return colors;
    }

    private static int color(Element element, Map<String, Integer> theme, int fallback) {
        for (Element c : children(element)) {
            String val = attr(c, "val");
            switch (local(c)) {
                case "srgbClr": return hex(val, fallback);
                case "sysClr": return hex(attr(c, "lastClr"), fallback);
                case "schemeClr": return theme.getOrDefault(val, fallback);
                default: break;
            }
        }
        return fallback;
    }

    private static int hex(String value, int fallback) {
        try {
            return value.length() == 6 ? 0xff000000 | Integer.parseInt(value, 16) : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String resolve(String part, String target) {
        if (target.isEmpty()) return null;
        try {
            URI to = new URI(target.replace(" ", "%20"));
            if (to.isAbsolute() || to.getAuthority() != null || to.getQuery() != null || to.getFragment() != null) return null;
            String path = new URI(null, null, "/" + part, null).resolve(to).normalize().getPath();
            if (path == null || !path.startsWith("/")) return null;
            for (String segment : path.split("/")) if ("..".equals(segment) || ".".equals(segment)) return null;
            return path.substring(1);
        } catch (URISyntaxException ex) {
            return null;
        }
    }

    private static String related(Map<String, Relationship> links, String type) {
        for (Relationship ref : links.values()) if (type.equals(ref.type)) return ref.part;
        return null;
    }

    private static String imageMime(String part) {
        String name = part.toLowerCase(Locale.ROOT);
        if (name.endsWith(".png")) return "image/png";
        if (name.endsWith(".jpeg") || name.endsWith(".jpg")) return "image/jpeg";
        if (name.endsWith(".gif")) return "image/gif";
        if (name.endsWith(".webp")) return "image/webp";
        return "";
    }

    private static Element child(Element parent, String name) {
        if (parent == null) return null;
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element && name.equals(n.getLocalName())) return (Element) n;
        }
        return null;
    }

    private static Element first(Element parent, String name) {
        if (parent == null) return null;
        return (Element) parent.getElementsByTagNameNS("*", name).item(0);
    }

    private static List<Element> children(Element parent) {
        List<Element> list = new ArrayList<>();
        if (parent != null) {
            for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) if (n instanceof Element) list.add((Element) n);
        }
        return list;
    }

    private static String local(Element element) {
        return element.getLocalName();
    }

    private static String attr(Element e, String name) {
        if (e == null) return "";
        if (e.hasAttribute(name)) return e.getAttribute(name);
        for (int i = 0; i < e.getAttributes().getLength(); i++) {
            Node a = e.getAttributes().item(i);
            if (name.equals(a.getLocalName())) return a.getNodeValue();
        }
        return "";
    }

    private static double number(Element e, String attr, double fallback) {
        try {
            double value = Double.parseDouble(attr(e, attr));
            return Double.isFinite(value) && Math.abs(value) < 1e11 ? value : fallback;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
