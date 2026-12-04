package ru.mioasis.docx.engine.tag.modifier;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import lombok.extern.slf4j.Slf4j;
import ru.mioasis.docx.document.docx.DocxDocument;
import ru.mioasis.docx.engine.pipeline.PipelineContext;
import ru.mioasis.docx.engine.pipeline.TagStrategy;
import ru.mioasis.docx.engine.utils.DocxXmlUtils;

/**
 * Стратегия предварительной обработки блоков {%fn ... %} перед рендерингом Jinjava.
 * 
 * Заменяет {%fn modifierName(args) %} → $___modifierName(args)
 * 
 * Это позволяет Jinjava не парсить модификаторы как блоки,
 * но при этом подставлять {{arg}} внутри аргументов.
 * 
 * Пример:
 *   {%fn date("YYYY MMMM d", {{date}}) %} → $___date("YYYY MMMM d", 2024-01-15)
 * 
 * Порядок выполнения:
 * 1. FnBlockPreprocessorStrategy (11) — замена {%fn ... %} → $___...
 * 2. JinjavaStrategy (12) — рендеринг {{ var }}, {% for %}, {% if %}
 * 3. ModifierStrategy (13) — $___modifier(args) → результат
 */
@Slf4j
public class FnBlockPreprocessorStrategy implements TagStrategy {

    /** Маркер для замены {%fn ... %} блоков — Jinjava не будет их парсить как блоки */
    private static final String FN_MARKER_PREFIX = "$___";

    /**
     * Паттерн параграфа DOCX: <w:p ...>...</w:p>.
     * Пробел после имени тега обязателен, чтобы не матчить <w:pPr>, <w:pStyle>
     * и самозакрывающиеся <w:p/>.
     */
    private static final Pattern DOCX_PARA_PATTERN = Pattern.compile(
        "(<w:p(?:\\s[^>]*)?>)(.*?)(</w:p>)", Pattern.DOTALL
    );

    /**
     * Паттерн текстового элемента DOCX: <w:t ...>текст</w:t>.
     * Пробел после имени тега обязателен, чтобы не матчить <w:tab/>, <w:tbl> и т.п.
     */
    private static final Pattern DOCX_TEXT_PATTERN = Pattern.compile(
        "<w:t(?:\\s[^>]*)?>(.*?)</w:t>", Pattern.DOTALL
    );

    @Override
    public void process(PipelineContext context) {
        log.debug("Preprocessing {%fn ... %} blocks...");

        if (context.getFormat() == PipelineContext.DocumentFormat.DOCX) {
            processDocx(context);
        }
    }

    @Override
    public int getPriority() {
        return 11; // Перед Jinjava (12) — заменяем {%fn ... %} → $___...
    }

    // ==================== DOCX ====================

    private void processDocx(PipelineContext context) {
        DocxDocument docxDoc = (DocxDocument) context.getDocument();
        if (docxDoc == null) {
            log.warn("DOCX document is null, skipping fn block preprocessing");
            return;
        }

        try {
            // 1. Сериализуем XWPFDocument в байты
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            docxDoc.getRawDocument().write(baos);
            byte[] zipBytes = baos.toByteArray();

            // 2. Обрабатываем XML-файлы в ZIP
            byte[] result = processZipEntries(zipBytes, this::processDocxXml);

            // 3. Перезагружаем документ
            docxDoc.reloadFromBytes(result);

            log.debug("DOCX fn blocks preprocessed");
        } catch (Exception e) {
            log.error("Failed to preprocess DOCX fn blocks", e);
        }
    }

    /**
     * Обрабатывает один XML-файл из DOCX (document.xml, header*.xml, footer*.xml).
     * Сначала нормализует разбитые Word'ом <w:t> элементы, затем ищет {%fn ... %}.
     */
    private String processDocxXml(String xml) {
        xml = normalizeDocxXml(xml);
        return replaceFnBlocks(xml);
    }

    // ==================== Нормализация XML ====================

    /**
     * Нормализует XML DOCX: объединяет разбитые Word'ом <w:t> элементы в параграфах.
     * 
     * Word часто разбивает текст по разным <w:r> (run) элементам:
     * <w:r><w:t>{</w:t></w:r><w:r><w:t>{%fn lower({{userName}}) %}</w:t></w:r>
     * 
     * Этот метод объединяет текст всех <w:t> в параграфе в один <w:r>,
     * если параграф содержит {%fn.
     */
    private String normalizeDocxXml(String xml) {
        Matcher m = DOCX_PARA_PATTERN.matcher(xml);
        StringBuffer result = new StringBuffer();

        while (m.find()) {
            String paraOpen = m.group(1);
            String paraContent = m.group(2);
            String paraClose = m.group(3);
            String originalPara = m.group(0);

            // Собираем весь текст из <w:t> тегов
            String fullText = extractText(paraContent, DOCX_TEXT_PATTERN);

            if (fullText.contains("{%fn")) {
                // Параграф содержит {%fn — объединяем runs в один.
                // pPr и rPr ищем с учётом вложенности и самозакрывающихся элементов:
                // POI пишет пустой <w:rPr></w:rPr> как <w:rPr/>, и простой regex
                // иначе принимает его за открывающий тег и ломает структуру <w:r>.
                String pPr = DocxXmlUtils.findFirstElement(paraContent, "w:pPr");
                String rPr = DocxXmlUtils.findFirstTextRunProperties(paraContent);
                String encodedText = encodeXml(fullText);

                String newPara = paraOpen + pPr +
                    "<w:r>" + rPr +
                    "<w:t xml:space=\"preserve\">" + encodedText + "</w:t>" +
                    "</w:r>" + paraClose;

                m.appendReplacement(result, Matcher.quoteReplacement(newPara));
            } else {
                m.appendReplacement(result, Matcher.quoteReplacement(originalPara));
            }
        }
        m.appendTail(result);
        return result.toString();
    }

    // ==================== Замена {%fn ... %} → $___... ====================

    /**
     * Заменяет {%fn modifierName(args) %} на $___modifierName(args).
     */
    private String replaceFnBlocks(String xml) {
        log.debug("Replacing {%fn ... %} with $___...");
        StringBuilder result = new StringBuilder();
        int i = 0;
        int replacedCount = 0;

        while (i < xml.length()) {
            int startIdx = xml.indexOf("{%fn", i);
            if (startIdx < 0) {
                result.append(xml.substring(i));
                break;
            }

            result.append(xml.substring(i, startIdx));

            // Ищем имя модификатора после "{%fn " — пропускаем пробелы
            int nameStart = startIdx + 4;
            while (nameStart < xml.length() && xml.charAt(nameStart) == ' ') {
                nameStart++;
            }
            int nameEnd = nameStart;
            while (nameEnd < xml.length() && Character.isJavaIdentifierPart(xml.charAt(nameEnd))) {
                nameEnd++;
            }
            String modifierName = xml.substring(nameStart, nameEnd);

            // Ищем '(' после имени
            int openParenIdx = xml.indexOf('(', nameEnd);
            if (openParenIdx >= 0) {
                // Ищем закрывающую ')' с учётом вложенности
                int closeParenIdx = findClosingParen(xml, openParenIdx);
                if (closeParenIdx >= 0) {
                    // Проверяем, что после ")" идёт " %}"
                    int afterParen = closeParenIdx + 1;
                    while (afterParen < xml.length() && xml.charAt(afterParen) == ' ') {
                        afterParen++;
                    }
                    if (afterParen + 1 < xml.length() && xml.charAt(afterParen) == '%' && xml.charAt(afterParen + 1) == '}') {
                        // Нашли полный блок {%fn modifierName(args) %}
                        String args = xml.substring(openParenIdx + 1, closeParenIdx);
                        log.debug("  Replacing '{{%fn {}(...) %}}' at {} with $___{}(...)", modifierName, startIdx, modifierName);
                        result.append(FN_MARKER_PREFIX).append(modifierName).append("(").append(args).append(")");
                        i = afterParen + 2;
                        replacedCount++;
                        continue;
                    }
                }
            }

            // Не нашли корректный блок — оставляем как есть
            result.append("{%fn");
            i = startIdx + 4;
        }

        log.debug("  Replaced {} '{{%fn ... %}}' blocks", replacedCount);
        return result.toString();
    }

    /**
     * Находит индекс закрывающей скобки, соответствующей открывающей на startPos.
     * Учитывает вложенные скобки и строки в кавычках.
     */
    private int findClosingParen(String xml, int startPos) {
        int depth = 0;
        boolean inQuote = false;
        char quoteChar = 0;

        for (int i = startPos; i < xml.length(); i++) {
            char c = xml.charAt(i);

            if (inQuote) {
                if (c == quoteChar) {
                    inQuote = false;
                }
            } else {
                if (c == '"' || c == '\'') {
                    inQuote = true;
                    quoteChar = c;
                } else if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                    if (depth == 0) {
                        return i;
                    }
                }
            }
        }
        return -1;
    }

    // ==================== ZIP утилиты ====================

    /**
     * Обрабатывает XML-файлы внутри ZIP-архива.
     */
    private byte[] processZipEntries(byte[] zipBytes,
            java.util.function.Function<String, String> processor) throws IOException {

        // Читаем все записи из ZIP
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entries.put(entry.getName(), zis.readAllBytes());
            }
        }

        // Обрабатываем XML-файлы, которые могут содержать {%fn
        for (String key : new ArrayList<>(entries.keySet())) {
            if (shouldProcessXml(key)) {
                String xml = new String(entries.get(key), StandardCharsets.UTF_8);
                // Проверяем, есть ли в файле {%fn
                if (xml.contains("{%fn")) {
                    xml = processor.apply(xml);
                    entries.put(key, xml.getBytes(StandardCharsets.UTF_8));
                }
            }
        }

        // Записываем обратно в ZIP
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
     * Определяет, нужно ли обрабатывать данный XML-файл из ZIP.
     */
private boolean shouldProcessXml(String entryName) {
        return entryName.equals("word/document.xml")
            || entryName.matches("word/header\\d+\\.xml")
            || entryName.matches("word/footer\\d+\\.xml");
    }

    // ==================== Вспомогательные методы ====================

    /**
     * Извлекает весь текст из XML, используя указанный паттерн для текстовых элементов.
     * Декодирует XML-сущности.
     */
    private String extractText(String xml, Pattern textPattern) {
        StringBuilder text = new StringBuilder();
        Matcher m = textPattern.matcher(xml);
        while (m.find()) {
            text.append(decodeXml(m.group(1)));
        }
        return text.toString();
    }

    /**
     * Декодирует базовые XML-сущности.
     */
    private String decodeXml(String text) {
        return text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'");
    }

    /**
     * Кодирует спецсимволы в XML-сущности.
     */
    private String encodeXml(String text) {
        return text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;");
    }
}
