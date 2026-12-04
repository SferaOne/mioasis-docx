package ru.mioasis.docx.engine.tag.includes;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.*;
import org.commonmark.node.Node;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import ru.mioasis.docx.document.docx.DocxDocument;
import ru.mioasis.docx.engine.utils.HtmlToXwpf;

/**
 * Процессор для обработки include/import тегов в документах.
 * 
 * Поддерживаемые теги:
 * - {% include file.docx %} - включение содержимого файла целиком
 * - {% include file.md %} - включение markdown файла (конвертируется в HTML)
 * - {% from file.docx import block_name %} - импорт именованного блока из файла
 * - {% from file.md import block_name %} - импорт markdown блока
 * 
 * Блоки в файлах-источниках размечаются так:
 * {% set block_name %} ... {% endset %}
 */
@Slf4j
public class IncludeProcessor {
    
    private static final Pattern INCLUDE_TAG = Pattern.compile(
        "\\{%\\s*include\\s+([\\w./\\-]+\\.\\w+)\\s*%\\}"
    );
    
    private static final Pattern IMPORT_TAG = Pattern.compile(
        "\\{%\\s*from\\s+([\\w./\\-]+\\.\\w+)\\s+import\\s+(\\w+)\\s*%\\}"
    );
    
    private static final Pattern SET_BLOCK = Pattern.compile(
        "\\{%\\s*set\\s+(\\w+)\\s*%\\}(.*?)\\{%\\s*endset\\s*%\\}",
        Pattern.DOTALL
    );
    
    private static final Parser MARKDOWN_PARSER = Parser.builder().build();
    private static final HtmlRenderer HTML_RENDERER = HtmlRenderer.builder().build();
    
    private final Path baseDir;
    
    public IncludeProcessor(Path baseDir) {
        this.baseDir = baseDir != null ? baseDir : Paths.get(".");
    }
    
    /**
     * Обрабатывает все include теги в DOCX документе
     */
    public void processDocxIncludes(DocxDocument docxDoc) {
        if (docxDoc == null) {
            log.warn("DOCX document is null, skipping include processing");
            return;
        }
        
        // Обрабатываем параграфы (копируем список, так как могут добавляться новые)
        for (XWPFParagraph paragraph : new ArrayList<>(docxDoc.getParagraphs())) {
            replaceIncludeTagsInParagraph(paragraph);
        }
        
        // Обрабатываем таблицы
        for (XWPFTable table : docxDoc.getTables()) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    for (XWPFParagraph paragraph : new ArrayList<>(cell.getParagraphs())) {
                        replaceIncludeTagsInParagraph(paragraph);
                    }
                }
            }
        }
        
        log.debug("DOCX includes processed");
    }
    
    /**
     * Обрабатывает все import теги в DOCX документе
     */
    public void processDocxImports(DocxDocument docxDoc, Map<String, String> extractedBlocks) {
        if (docxDoc == null) {
            log.warn("DOCX document is null, skipping import processing");
            return;
        }
        
        // Заменяем теги на содержимое блоков
        for (XWPFParagraph paragraph : new ArrayList<>(docxDoc.getParagraphs())) {
            replaceImportTagsInParagraph(paragraph, extractedBlocks);
        }
        
        for (XWPFTable table : docxDoc.getTables()) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    for (XWPFParagraph paragraph : new ArrayList<>(cell.getParagraphs())) {
                        replaceImportTagsInParagraph(paragraph, extractedBlocks);
                    }
                }
            }
        }
        
        log.debug("DOCX imports processed");
    }
    
    // ==================== DOCX обработка ====================
    
    /**
     * Заменяет include теги в параграфе с сохранением форматирования
     */
    private void replaceIncludeTagsInParagraph(XWPFParagraph paragraph) {
        List<XWPFRun> runs = paragraph.getRuns();
        if (runs == null || runs.isEmpty()) {
            return;
        }
        
        // Собираем весь текст параграфа
        StringBuilder fullText = new StringBuilder();
        for (XWPFRun run : runs) {
            String text = run.getText(0);
            fullText.append(text != null ? text : "");
        }
        
        String text = fullText.toString();
        
        // Проверяем наличие тегов include/import
        if (!text.contains("{% include") && !text.contains("{% from")) {
            return;
        }
        
        // Заменяем include теги на HTML
        text = processIncludeTags(text);
        
        // Очищаем параграф и вставляем HTML с форматированием
        clearParagraph(paragraph);
        if (!text.isEmpty()) {
            HtmlToXwpf.appendHtmlToParagraph(paragraph, text);
        }
    }
    
    /**
     * Заменяет import теги в параграфе с сохранением форматирования
     */
    private void replaceImportTagsInParagraph(XWPFParagraph paragraph, Map<String, String> extractedBlocks) {
        List<XWPFRun> runs = paragraph.getRuns();
        if (runs == null || runs.isEmpty()) {
            return;
        }
        
        StringBuilder fullText = new StringBuilder();
        for (XWPFRun run : runs) {
            String text = run.getText(0);
            fullText.append(text != null ? text : "");
        }
        
        String text = fullText.toString();
        
        if (!text.contains("{% from")) {
            return;
        }
        
        // Заменяем import теги на HTML
        text = processImportTags(text, extractedBlocks);
        
        // Очищаем параграф и вставляем HTML с форматированием
        clearParagraph(paragraph);
        if (!text.isEmpty()) {
            HtmlToXwpf.appendHtmlToParagraph(paragraph, text);
        }
    }
    
    // ==================== Обработка тегов ====================
    
    /**
     * Заменяет все include теги в тексте на HTML
     */
    private String processIncludeTags(String text) {
        Matcher matcher = INCLUDE_TAG.matcher(text);
        StringBuilder result = new StringBuilder();
        
        while (matcher.find()) {
            String fileName = matcher.group(1);
            String html = loadAndProcessInclude(fileName);
            matcher.appendReplacement(result, Matcher.quoteReplacement(html != null ? html : ""));
        }
        matcher.appendTail(result);
        
        return result.toString();
    }
    
    /**
     * Загружает и обрабатывает include файл, возвращает HTML
     */
    private String loadAndProcessInclude(String fileName) {
        try {
            FileType fileType = getFileType(fileName);
            String content = loadExternalFileContent(baseDir, fileName, fileType);
            
            switch (fileType) {
                case MARKDOWN -> content = convertMarkdownToHtml(content);
                case DOCX -> { /* уже HTML из convertDocxXmlToHtml */ }
                default -> {
                    log.warn("Unknown file type for include: {}", fileName);
                    content = "";
                }
            }
            return content;
        } catch (IOException e) {
            log.error("Failed to load include file: {}", fileName, e);
            return "";
        }
    }
    
    /**
     * Заменяет все import теги в тексте на HTML
     */
    private String processImportTags(String text, Map<String, String> extractedBlocks) {
        Matcher matcher = IMPORT_TAG.matcher(text);
        StringBuilder result = new StringBuilder();
        
        while (matcher.find()) {
            String fileName = matcher.group(1);
            String blockName = matcher.group(2);
            String html = loadImportBlock(fileName, blockName, extractedBlocks);
            matcher.appendReplacement(result, Matcher.quoteReplacement(html != null ? html : ""));
        }
        matcher.appendTail(result);
        
        return result.toString();
    }
    
    /**
     * Загружает именованный блок из файла и возвращает HTML.
     * Ищет блок, размеченный как {% set block_name %}...{% endset %}
     */
    private String loadImportBlock(String fileName, String blockName, Map<String, String> extractedBlocks) {
        // Сначала проверяем кэш извлечённых блоков (уже конвертированных в HTML)
        if (extractedBlocks.containsKey(blockName)) {
            return extractedBlocks.get(blockName);
        }
        
        // Пытаемся загрузить из внешнего файла
        try {
            FileType fileType = getFileType(fileName);
            String content = loadExternalFileContent(baseDir, fileName, fileType);
            
            Map<String, String> blocks = extractBlocksFromContent(content);
            String blockContent = blocks.get(blockName);
            
            if (blockContent != null) {
                // Markdown конвертируем в HTML, DOCX уже HTML
                if (fileType == FileType.MARKDOWN) {
                    blockContent = convertMarkdownToHtml(blockContent);
                }
                extractedBlocks.put(blockName, blockContent);
                return blockContent;
            }
            
            log.warn("Block '{}' not found in file: {}", blockName, fileName);
            return "";
        } catch (IOException e) {
            log.error("Failed to load import block: {} from {}", blockName, fileName, e);
            return "";
        }
    }
    
    /**
     * Загружает содержимое внешнего файла с учётом типа файла.
     * - .md: читает как текст
     * - .docx: читает как ZIP, извлекает текст из word/document.xml
     */
    private String loadExternalFileContent(Path baseDir, String fileName, FileType fileType) throws IOException {
        // Приводим baseDir к абсолютному пути для корректной проверки безопасности
        Path safeBaseDir = baseDir.toAbsolutePath().normalize();
        Path filePath = safeBaseDir.resolve(fileName).normalize();
        
        if (!filePath.startsWith(safeBaseDir)) {
            throw new SecurityException("Invalid file path: " + fileName);
        }
        
        if (!Files.exists(filePath)) {
            throw new FileNotFoundException("Template file not found: " + filePath);
        }
        
        return switch (fileType) {
            case MARKDOWN -> Files.readString(filePath, StandardCharsets.UTF_8);
            case DOCX -> extractTextFromDocx(filePath);
            default -> throw new IOException("Unsupported file type: " + fileType);
        };
    }
    
    /**
     * Извлекает текст из DOCX файла (ZIP), конвертируя в HTML с сохранением форматирования.
     */
    private String extractTextFromDocx(Path docxPath) throws IOException {
        try (var fis = new FileInputStream(docxPath.toFile());
             java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(fis)) {
            
            java.util.zip.ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.getName().equals("word/document.xml")) {
                    String xml = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                    return convertDocxXmlToHtml(xml);
                }
            }
        }
        return "";
    }
    
    /**
     * Извлекает именованные блоки из содержимого файла.
     * Блоки размечены как {% set block_name %}...{% endset %}
     */
    public Map<String, String> extractBlocksFromContent(String content) {
        Map<String, String> blocks = new HashMap<>();
        
        Matcher matcher = SET_BLOCK.matcher(content);
        while (matcher.find()) {
            String blockName = matcher.group(1);
            String blockContent = matcher.group(2).trim();
            blocks.put(blockName, blockContent);
        }
        
        return blocks;
    }
    
    /**
     * Определяет тип файла по расширению
     */
    public static FileType getFileType(String fileName) {
        if (fileName.endsWith(".md")) {
            return FileType.MARKDOWN;
        } else if (fileName.endsWith(".docx")) {
            return FileType.DOCX;
        }
        return FileType.UNKNOWN;
    }
    
    // ==================== Конвертация контента ====================
    
    /**
     * Конвертирует markdown в HTML
     */
    private String convertMarkdownToHtml(String markdown) {
        if (markdown == null || markdown.trim().isEmpty()) {
            return "";
        }
        
        try {
            Node document = MARKDOWN_PARSER.parse(markdown);
            return HTML_RENDERER.render(document).trim();
        } catch (Exception e) {
            log.warn("Markdown conversion failed, returning raw text: {}", e.getMessage());
            return markdown;
        }
    }
    
    /**
     * Экранирует специальные HTML-символы в plain text,
     * чтобы Jsoup не интерпретировал их как HTML-теги.
     */
    private String escapeHtml(String text) {
        if (text == null) return "";
        return text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;");
    }
    
    /**
     * Конвертирует XML из DOCX (word/document.xml) в HTML с сохранением форматирования.
     * Сохраняет: жирный, курсив, подчёркивание, зачёркивание, размер шрифта, цвет.
     * Также сохраняет переносы строк между параграфами для поиска блоков {% set %}.
     */
    private String convertDocxXmlToHtml(String xml) {
        StringBuilder html = new StringBuilder();
        
        // Разбиваем на параграфы <w:p>...</w:p>
        Pattern paraPattern = Pattern.compile("<w:p[\\s>](.*?)</w:p>", Pattern.DOTALL);
        Matcher paraMatcher = paraPattern.matcher(xml);
        
        while (paraMatcher.find()) {
            String paraContent = paraMatcher.group(1);
            
            // Извлекаем runs <w:r>...</w:r> внутри параграфа
            Pattern runPattern = Pattern.compile("<w:r[\\s>](.*?)</w:r>", Pattern.DOTALL);
            Matcher runMatcher = runPattern.matcher(paraContent);
            
            StringBuilder paraHtml = new StringBuilder();
            while (runMatcher.find()) {
                String runContent = runMatcher.group(1);
                paraHtml.append(convertRunToHtml(runContent));
            }
            
            // Если параграф пустой (нет runs), проверяем текст напрямую
            if (paraHtml.isEmpty()) {
                String text = extractTextFromRun(paraContent);
                if (!text.isEmpty()) {
                    paraHtml.append(escapeHtml(text));
                }
            }
            
            // Добавляем параграф в HTML
            if (!paraHtml.isEmpty()) {
                html.append("<p>").append(paraHtml).append("</p>\n");
            } else {
                html.append("<p></p>\n");
            }
        }
        
        return html.toString().trim();
    }
    
    /**
     * Конвертирует содержимое одного run (<w:r>) в HTML с форматированием.
     */
    private String convertRunToHtml(String runContent) {
        // Извлекаем текст из <w:t> тегов
        String text = extractTextFromRun(runContent);
        if (text.isEmpty()) {
            return "";
        }
        
        // Экранируем HTML
        text = escapeHtml(text);
        
        // Парсим свойства run (<w:rPr>)
        StringBuilder openTags = new StringBuilder();
        StringBuilder closeTags = new StringBuilder();
        
        Pattern rprPattern = Pattern.compile("<w:rPr[\\s>](.*?)</w:rPr>", Pattern.DOTALL);
        Matcher rprMatcher = rprPattern.matcher(runContent);
        if (rprMatcher.find()) {
            String rpr = rprMatcher.group(1);
            
            // Жирный <w:b/>
            if (rpr.contains("<w:b")) {
                openTags.append("<b>");
                closeTags.insert(0, "</b>");
            }
            
            // Курсив <w:i/>
            if (rpr.contains("<w:i")) {
                openTags.append("<i>");
                closeTags.insert(0, "</i>");
            }
            
            // Подчёркивание <w:u w:val="..."/>
            if (rpr.contains("<w:u")) {
                openTags.append("<u>");
                closeTags.insert(0, "</u>");
            }
            
            // Зачёркивание <w:strike/>
            if (rpr.contains("<w:strike")) {
                openTags.append("<s>");
                closeTags.insert(0, "</s>");
            }
            
            // Размер шрифта <w:sz w:val="48"/> (в полупунктах)
            Pattern szPattern = Pattern.compile("<w:sz\\s+w:val=\"(\\d+)\"");
            Matcher szMatcher = szPattern.matcher(rpr);
            if (szMatcher.find()) {
                int halfPoints = Integer.parseInt(szMatcher.group(1));
                int points = halfPoints / 2;
                openTags.append("<span style=\"font-size:").append(points).append("pt\">");
                closeTags.insert(0, "</span>");
            }
            
            // Цвет <w:color w:val="FF0000"/>
            Pattern colorPattern = Pattern.compile("<w:color\\s+w:val=\"([0-9A-Fa-f]{6})\"");
            Matcher colorMatcher = colorPattern.matcher(rpr);
            if (colorMatcher.find()) {
                String color = colorMatcher.group(1);
                openTags.append("<span style=\"color:#").append(color).append("\">");
                closeTags.insert(0, "</span>");
            }
        }
        
        return openTags.toString() + text + closeTags.toString();
    }
    
    /**
     * Извлекает текст из содержимого run (из <w:t> тегов).
     */
    private String extractTextFromRun(String runContent) {
        StringBuilder text = new StringBuilder();
        Pattern textPattern = Pattern.compile("<w:t[^>]*>(.*?)</w:t>", Pattern.DOTALL);
        Matcher textMatcher = textPattern.matcher(runContent);
        while (textMatcher.find()) {
            text.append(textMatcher.group(1));
        }
        // Декодируем XML-сущности
        return decodeXmlEntities(text.toString());
    }
    
    /**
     * Декодирует базовые XML-сущности.
     */
    private String decodeXmlEntities(String text) {
        return text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'");
    }
    
    /**
     * Типы файлов
     */
    public enum FileType {
        MARKDOWN, DOCX, UNKNOWN
    }
    
    private static void clearParagraph(XWPFParagraph paragraph) {
        for (int i = paragraph.getRuns().size() - 1; i >= 0; i--) {
            paragraph.removeRun(i);
        }
    }
}
