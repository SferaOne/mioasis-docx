package ru.mioasis.docx.engine.tag.image;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.*;
import lombok.extern.slf4j.Slf4j;
import org.w3c.dom.*;
import ru.mioasis.docx.document.docx.DocxDocument;
import ru.mioasis.docx.engine.pipeline.PipelineContext;
import ru.mioasis.docx.engine.pipeline.TagStrategy;

/**
 * Стратегия обработки изображений в DOCX.
 * <p>
 * Ищет в XML шаблоны {{ var | image }}, загружает изображения
 * через ImageLoader (http/s3/ftp/file/data/QR GET) и подставляет в документ.
 * <p>
 * Выполняется в два прохода:
 * 1. Первый проход: заменяет {{ var | image }} на pic_{uuid} в текстовых узлах
 *    и переименовывает заглушки DOCX (pic:cNvPr/@name) в pic_{uuid}
 * 2. Второй проход: подставляет реальные изображения по переименованным заглушкам
 * <p>
 * Priority: 0 (выполняется первой, до Jinjava).
 */
@Slf4j
public class ImageStrategy implements TagStrategy {

    private static final String NS_A_MAIN = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String NS_PICTURE = "http://schemas.openxmlformats.org/drawingml/2006/picture";
    private static final String NS_RELSHIPS = "http://schemas.openxmlformats.org/package/2006/relationships";

    /** Паттерн Jinjava-шаблона изображения: {{ stamp | image }} */
    private static final Pattern IMAGE_TAG_PATTERN = Pattern.compile("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*\\|\\s*image\\s*\\}\\}", Pattern.CASE_INSENSITIVE);

    @Override
    public void process(PipelineContext context) {
        log.debug("Processing images...");

        if (context.getFormat() == PipelineContext.DocumentFormat.DOCX) {
            processDocx(context);
        }
    }

    @Override
    public int getPriority() {
        return 5; // После Jinjava (6) - чтобы placeholder'ы уже были обработаны
    }

    private void processDocx(PipelineContext context) {
        DocxDocument docxDoc = (DocxDocument) context.getDocument();
        if (docxDoc == null) {
            log.warn("DOCX document is null, skipping image processing");
            return;
        }

        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            docxDoc.getRawDocument().write(baos);
            byte[] zipBytes = baos.toByteArray();

            byte[] result = processZip(zipBytes, context);
            docxDoc.reloadFromBytes(result);

            log.debug("DOCX images processed");
        } catch (Exception e) {
            log.error("Failed to process DOCX images", e);
        }
    }

    private byte[] processZip(byte[] zipBytes, PipelineContext context) throws Exception {
        // Распаковываем ZIP
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entries.put(entry.getName(), zis.readAllBytes());
            }
        }

        String documentXml = new String(entries.get("word/document.xml"), StandardCharsets.UTF_8);
        String relsPath = "word/_rels/document.xml.rels";
        String relsXml = new String(entries.getOrDefault(relsPath, new byte[0]), StandardCharsets.UTF_8);

        // ==========================================
        // ПЕРВЫЙ ПРОХОД: переименование заглушек
        // ==========================================
        
        // 1. Находим все Jinjava-шаблоны изображений в document.xml (уникализируем по порядку)
        Matcher tagMatcher = IMAGE_TAG_PATTERN.matcher(documentXml);
        Set<String> imageVarNamesSet = new LinkedHashSet<>();
        while (tagMatcher.find()) {
            String varName = tagMatcher.group(1);
            imageVarNamesSet.add(varName);
            log.debug("Found image tag with variable: {}", varName);
        }
        List<String> imageVarNames = new ArrayList<>(imageVarNamesSet);

        if (imageVarNames.isEmpty()) {
            log.debug("No image tags found in document.xml");
            return rebuildZip(entries);
        }

        log.debug("Found {} image variable names: {}", imageVarNames.size(), imageVarNames);

        // 2. Загружаем изображения из данных контекста (http/s3/ftp/file/data/QR GET)
        ImageLoader imageLoader = new ImageLoader(context.getBaseDir());
        List<ImageInfo> imagesList = new ArrayList<>();
        for (String varName : imageVarNames) {
            Object value = context.getData() != null ? context.getData().get(varName) : null;
            log.debug("Looking for data key '{}': {}", varName, value);
            String path = coerceImageSource(value);
            if (path == null || path.isBlank()) {
                log.warn("No usable image source for '{}'", varName);
                continue;
            }
            try {
                byte[] imageBytes = imageLoader.load(path);
                String uuid = UUID.randomUUID().toString();
                String picName = "pic_" + uuid;
                String extension = ImageLoader.detectExtension(imageBytes, path);
                String targetPath = "image" + (imagesList.size() + 1) + "." + extension;
                ImageInfo info = new ImageInfo(imageBytes, picName, targetPath);
                imagesList.add(info);
                log.debug("Image loaded: {} -> {} ({} bytes)", varName, picName, imageBytes.length);
            } catch (Exception e) {
                log.warn("Failed to load image for '{}' from {}: {}", varName, ImageLoader.sanitizeUrl(path), e.getMessage());
            }
        }

        if (imagesList.isEmpty()) {
            log.warn("No images could be loaded, available data keys: {}", context.getData().keySet());
            return rebuildZip(entries);
        }

        log.debug("Loaded {} images with pic names: {}", imagesList.size(), 
            imagesList.stream().map(i -> i.picName).toList());

        // 3. Создаем DOM-документ для работы с XML
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        DocumentBuilder db = dbf.newDocumentBuilder();
        Document doc = db.parse(new ByteArrayInputStream(documentXml.getBytes(StandardCharsets.UTF_8)));

        XPathFactory xPathFactory = XPathFactory.newInstance();
        XPath xpath = xPathFactory.newXPath();
        xpath.setNamespaceContext(new DocxNamespaceContext());

        // 4. Заменяем {{ varName | image }} на pic_{uuid} в текстовых узлах
        replaceImageTags(doc, imagesList);

        // 5. Переименовываем заглушки DOCX: pic:cNvPr/@name → pic_{uuid}
        renameImagePlaceholders(doc, xpath, imagesList);

        // Сохраняем изменённый XML
        documentXml = nodeToString(doc);
        log.debug("First pass completed: tags replaced and placeholders renamed");

        // ==========================================
        // ВТОРОЙ ПРОХОД: замена изображений
        // ==========================================
        
        // Пересоздаём DOM для второго прохода
        doc = db.parse(new ByteArrayInputStream(documentXml.getBytes(StandardCharsets.UTF_8)));
        
        // Ищем все a:graphicData (используем local-name для надёжности)
        String xpathExpression = "//*[local-name()='graphicData']";
        NodeList graphicDataNodes = (NodeList) xpath.evaluate(xpathExpression, doc, XPathConstants.NODESET);

        log.debug("Found {} graphicData elements via XPath", graphicDataNodes.getLength());

        int imagesProcessed = 0;
        int relationshipIndex = 2; // rId1 уже занят styles
        Map<String, ImageInfo> picNameToImageInfo = new LinkedHashMap<>();
        for (ImageInfo info : imagesList) {
            picNameToImageInfo.put(info.picName, info);
        }

        for (int i = 0; i < graphicDataNodes.getLength(); i++) {
            Node graphicData = graphicDataNodes.item(i);
            log.debug("Processing graphicData #{}", i);

            String uri = graphicData.getAttributes().getNamedItem("uri").getTextContent();
            log.debug("  URI: {}", uri);
            if (!NS_PICTURE.equals(uri)) {
                log.debug("  Skipping non-picture graphicData");
                continue;
            }

            // Получаем r:embed
            String rEmbed = getREmbed(graphicData);
            log.debug("  Final r:embed: {}", rEmbed);
            if (rEmbed == null || rEmbed.isEmpty()) {
                continue;
            }

            // Ищем pic:cNvPr/@name через обход DOM
            String picName = findCnvPrName(graphicData);
            log.debug("  pic:cNvPr/@name: '{}'", picName);

            if (picName == null || picName.isEmpty()) {
                continue;
            }

            // Проверяем, есть ли это изображение в нашем списке
            ImageInfo imageInfo = picNameToImageInfo.get(picName);
            if (imageInfo == null) {
                log.debug("  No matching image for placeholder: {}", picName);
                continue;
            }

            log.debug("  Found matching image: {} -> {} ({} bytes)", picName, imageInfo.targetPath, imageInfo.bytes.length);

            // Генерируем новый rId
            String newREmbed = "rId" + relationshipIndex++;
            log.debug("  New rId: {}", newREmbed);

            // Обновляем relsXml
            relsXml = addNewRelationship(relsXml, newREmbed, imageInfo.targetPath);
            
            // Обновляем r:embed в document.xml
            documentXml = documentXml.replace("r:embed=\"" + rEmbed + "\"", "r:embed=\"" + newREmbed + "\"");
            
            // Добавляем media-файл
            String fullMediaPath = "word/" + imageInfo.targetPath;
            if (!entries.containsKey(fullMediaPath)) {
                entries.put(fullMediaPath, imageInfo.bytes);
                log.debug("  Added media file: {}", fullMediaPath);
            } else {
                log.debug("  Media file already exists: {}", fullMediaPath);
            }

            imagesProcessed++;
            log.debug("  Processed: {} ({} bytes)", imageInfo.targetPath, imageInfo.bytes.length);
        }

        if (imagesProcessed > 0) {
            log.debug("Processed {} images", imagesProcessed);
        }

        updateContentTypes(entries, imagesList);

        entries.put("word/document.xml", documentXml.getBytes(StandardCharsets.UTF_8));
        entries.put(relsPath, relsXml.getBytes(StandardCharsets.UTF_8));

        return rebuildZip(entries);
    }

    /**
     * Заменяет {{ varName | image }} на pic_{uuid} в текстовых узлах XML
     */
    private void replaceImageTags(Document doc, List<ImageInfo> imagesList) {
        // Ищем все текстовые узлы
        NodeList textNodes = doc.getElementsByTagNameNS("*", "#text");
        
        for (int i = 0; i < textNodes.getLength(); i++) {
            Text textNode = (Text) textNodes.item(i);
            String originalText = textNode.getData();
            String newText = originalText;
            
            Matcher matcher = IMAGE_TAG_PATTERN.matcher(newText);
            int imageIndex = 0;
            
            while (matcher.find() && imageIndex < imagesList.size()) {
                String picName = imagesList.get(imageIndex).picName;
                newText = newText.replace(matcher.group(0), picName);
                matcher.reset(newText);
                imageIndex++;
            }
            
            if (!newText.equals(originalText)) {
                textNode.setData(newText);
                log.debug("Replaced text: '{}' -> '{}'", originalText, newText);
            }
        }
    }

    /**
     * Переименовывает заглушки DOCX: pic:cNvPr/@name → pic_{uuid}
     */
    private void renameImagePlaceholders(Document doc, XPath xpath, List<ImageInfo> imagesList) throws Exception {
        String xpathExpression = "//*[local-name()='cNvPr']";
        NodeList cnvPrNodes = (NodeList) xpath.evaluate(xpathExpression, doc, XPathConstants.NODESET);

        log.debug("Found {} cNvPr elements", cnvPrNodes.getLength());

        for (int i = 0; i < cnvPrNodes.getLength() && i < imagesList.size(); i++) {
            Node cnvPr = cnvPrNodes.item(i);
            Attr nameAttr = (Attr) cnvPr.getAttributes().getNamedItem("name");
            if (nameAttr != null) {
                String oldName = nameAttr.getValue();
                String newName = imagesList.get(i).picName;
                nameAttr.setValue(newName);
                log.debug("Renamed placeholder: '{}' -> '{}'", oldName, newName);
            }
        }
    }

    /**
     * Получает r:embed из graphicData
     */
    private String getREmbed(Node graphicData) {
        // Ищем blip рекурсивно через обход DOM
        return findBlipREmbed(graphicData);
    }
    
    /**
     * Рекурсивно ищет blip элемент и возвращает r:embed
     */
    private String findBlipREmbed(Node node) {
        if (node == null) return null;
        
        // Проверяем текущий узел
        if (isBlipElement(node)) {
            NamedNodeMap attrs = node.getAttributes();
            if (attrs != null) {
                for (int j = 0; j < attrs.getLength(); j++) {
                    Node attr = attrs.item(j);
                    if ("embed".equals(attr.getLocalName())) {
                        log.debug("  Found r:embed via localName: {}", attr.getNodeValue());
                        return attr.getNodeValue();
                    }
                }
            }
        }
        
        // Рекурсивно обходим дочерние узлы
        NodeList children = node.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            String result = findBlipREmbed(children.item(i));
            if (result != null) {
                return result;
            }
        }
        
        return null;
    }
    
    /**
     * Проверяет, является ли узел элементом pic:blip (по localName)
     */
    private boolean isBlipElement(Node node) {
        return node.getNodeType() == Node.ELEMENT_NODE && "blip".equals(node.getLocalName());
    }
    
    /**
     * Ищет имя placeholder в pic:cNvPr/@name через обход DOM
     */
    private String findCnvPrName(Node graphicData) {
        NodeList children = graphicData.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE && "pic".equals(child.getLocalName())) {
                NodeList picChildren = child.getChildNodes();
                for (int j = 0; j < picChildren.getLength(); j++) {
                    Node nvPicPr = picChildren.item(j);
                    if (nvPicPr.getNodeType() == Node.ELEMENT_NODE && "nvPicPr".equals(nvPicPr.getLocalName())) {
                        NodeList nvChildren = nvPicPr.getChildNodes();
                        for (int k = 0; k < nvChildren.getLength(); k++) {
                            Node cNvPr = nvChildren.item(k);
                            if (cNvPr.getNodeType() == Node.ELEMENT_NODE && "cNvPr".equals(cNvPr.getLocalName())) {
                                NamedNodeMap attrs = cNvPr.getAttributes();
                                if (attrs != null) {
                                    Node nameAttr = attrs.getNamedItem("name");
                                    if (nameAttr != null) {
                                        return nameAttr.getNodeValue();
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    /**
     * Конвертирует Node в String
     */
    private String nodeToString(Node node) throws Exception {
        javax.xml.transform.TransformerFactory tf = javax.xml.transform.TransformerFactory.newInstance();
        javax.xml.transform.Transformer transformer = tf.newTransformer();
        transformer.setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION, "yes");
        javax.xml.transform.dom.DOMSource source = new javax.xml.transform.dom.DOMSource(node);
        java.io.StringWriter writer = new java.io.StringWriter();
        javax.xml.transform.stream.StreamResult result = new javax.xml.transform.stream.StreamResult(writer);
        transformer.transform(source, result);
        return writer.toString();
    }

    /**
     * Добавляет новое отношение в relsXml
     */
    private String addNewRelationship(String relsXml, String rId, String targetPath) {
        String newRel = String.format(
            "<Relationship Id=\"%s\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"%s\"/>",
            rId, targetPath
        );
        
        // Вставляем перед закрывающим тегом
        return relsXml.replace("</Relationships>", newRel + "</Relationships>");
    }


    private String detectImageExtension(byte[] imageBytes) {
        return ImageLoader.detectExtension(imageBytes, null);
    }

    /** Строка или {"url":"..."}. */
    @SuppressWarnings("unchecked")
    private static String coerceImageSource(Object value) {
        if (value == null) return null;
        if (value instanceof Map) {
            Map<String, Object> map = (Map<String, Object>) value;
            for (String key : List.of("url", "src", "href", "path", "uri")) {
                Object v = map.get(key);
                if (v != null && !v.toString().isBlank()) {
                    return v.toString().trim();
                }
            }
            return null;
        }
        String s = value.toString().trim();
        return s.isEmpty() ? null : s;
    }

    private void updateContentTypes(Map<String, byte[]> entries, Collection<ImageInfo> images) {
        byte[] ctBytes = entries.get("[Content_Types].xml");
        if (ctBytes == null) {
            return;
        }

        String contentTypes = new String(ctBytes, StandardCharsets.UTF_8);
        Set<String> extensions = new LinkedHashSet<>();
        for (ImageInfo info : images) {
            extensions.add(detectImageExtension(info.bytes));
        }

        for (String ext : extensions) {
            String mimeType = getContentType(ext);
            String defaultEntry = "<Default Extension=\"" + ext + "\" ContentType=\"" + mimeType + "\"/>";
            if (!contentTypes.contains("Extension=\"" + ext + "\"")) {
                contentTypes = contentTypes.replace("</Types>", defaultEntry + "</Types>");
            }
        }

        entries.put("[Content_Types].xml", contentTypes.getBytes(StandardCharsets.UTF_8));
    }

    private String getContentType(String extension) {
        return switch (extension) {
            case "jpeg", "jpg" -> "image/jpeg";
            case "png" -> "image/png";
            case "gif" -> "image/gif";
            case "bmp" -> "image/bmp";
            default -> "image/png";
        };
    }

    private byte[] rebuildZip(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }

    /**
     * Вспомогательный класс для хранения информации об изображении
     */
    private static class ImageInfo {
        final byte[] bytes;
        final String picName;
        final String targetPath;

        ImageInfo(byte[] bytes, String picName, String targetPath) {
            this.bytes = bytes;
            this.picName = picName;
            this.targetPath = targetPath;
        }
    }

    public static class DocxNamespaceContext implements NamespaceContext {
        @Override
        public String getNamespaceURI(String prefix) {
            return switch (prefix) {
                case "a" -> NS_A_MAIN;
                case "pic" -> NS_PICTURE;
                case "r" -> NS_RELSHIPS;
                default -> XMLConstants.NULL_NS_URI;
            };
        }

        @Override
        public String getPrefix(String namespaceURI) {
            return switch (namespaceURI) {
                case NS_A_MAIN -> "a";
                case NS_PICTURE -> "pic";
                case NS_RELSHIPS -> "r";
                default -> null;
            };
        }

        @Override
        public Iterator<String> getPrefixes(String namespaceURI) {
            return Collections.singletonList(getPrefix(namespaceURI)).iterator();
        }
    }
}
