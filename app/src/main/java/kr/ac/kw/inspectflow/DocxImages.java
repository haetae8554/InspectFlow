package kr.ac.kw.inspectflow;

import android.graphics.BitmapFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipFile;

final class DocxImages {
    private DocxImages() {}

    static Map<String, File> append(ZipFile zip, Document document, Element body, List<File> photos,
                                    Map<String, byte[]> replacements) throws IOException {
        Map<String, File> images = new LinkedHashMap<>();
        if (photos.isEmpty()) return images;

        Document relationships = zip.getEntry(DocxTemplate.RELATIONSHIPS) == null
                ? fragment("<Relationships xmlns=\"" + DocxTemplate.REL + "\"/>")
                : DocxTemplate.readXml(zip, DocxTemplate.RELATIONSHIPS);
        Document types = DocxTemplate.readXml(zip, DocxTemplate.TYPES);
        int drawingId = nextDrawingId(document);
        DocxTemplate.appendParagraph(body, "첨부 사진");
        for (File photo : photos) {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(photo.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("첨부 사진을 읽을 수 없습니다.");

            String token = UUID.randomUUID().toString().replace("-", "");
            String image = "media/inspectflow-" + token + ".jpg";
            String relId = "rIdInspectFlow" + token;
            Element relationship = relationships.createElementNS(DocxTemplate.REL, "Relationship");
            relationship.setAttribute("Id", relId);
            relationship.setAttribute("Type", "http://schemas.openxmlformats.org/officeDocument/2006/relationships/image");
            relationship.setAttribute("Target", image);
            relationships.getDocumentElement().appendChild(relationship);

            Element override = types.createElementNS(DocxTemplate.TYPE_NS, "Override");
            override.setAttribute("PartName", "/word/" + image);
            override.setAttribute("ContentType", "image/jpeg");
            types.getDocumentElement().appendChild(override);
            images.put("word/" + image, photo);

            double scale = Math.min(4_300_000.0 / bounds.outWidth, 3_500_000.0 / bounds.outHeight);
            int width = (int) (bounds.outWidth * scale);
            int height = (int) (bounds.outHeight * scale);
            appendDrawing(document, body, relId, drawingId++, width, height);
        }
        replacements.put(DocxTemplate.RELATIONSHIPS, DocxTemplate.xmlBytes(relationships));
        replacements.put(DocxTemplate.TYPES, DocxTemplate.xmlBytes(types));
        return images;
    }

    private static int nextDrawingId(Document document) {
        int highest = 0;
        NodeList properties = document.getElementsByTagNameNS(DocxTemplate.WP, "docPr");
        for (int index = 0; index < properties.getLength(); index++) {
            Element item = (Element) properties.item(index);
            try {
                highest = Math.max(highest, Integer.parseInt(item.getAttribute("id")));
            } catch (NumberFormatException ignored) {
                // A malformed pre-existing ID is not reused.
            }
        }
        return highest + 1;
    }

    private static void appendDrawing(Document document, Element body, String id, int drawingId, int width, int height)
            throws IOException {
        String xml = drawing(id, drawingId, width, height);
        body.insertBefore(document.importNode(fragment(xml).getDocumentElement(), true), DocxTemplate.first(body, "sectPr"));
    }

    static String drawing(String id, int drawingId, int width, int height) {
        return String.format(Locale.ROOT, """
                <w:p xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
                     xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
                     xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                     xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"
                     xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <w:r><w:drawing><wp:inline>
                    <wp:extent cx="%1$d" cy="%2$d"/><wp:docPr id="%3$d" name="Inspection photo %3$d"/>
                    <a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture">
                      <pic:pic><pic:nvPicPr><pic:cNvPr id="%3$d" name="Inspection photo %3$d"/><pic:cNvPicPr/></pic:nvPicPr>
                      <pic:blipFill><a:blip r:embed="%4$s"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>
                      <pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="%1$d" cy="%2$d"/></a:xfrm>
                      <a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic>
                    </a:graphicData></a:graphic>
                  </wp:inline></w:drawing></w:r>
                </w:p>
                """, width, height, drawingId, id);
    }

    private static Document fragment(String xml) throws IOException {
        return DocxTemplate.parseXml(xml.getBytes(StandardCharsets.UTF_8));
    }
}
