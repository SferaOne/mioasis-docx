package ru.mioasis.docx.engine.tag.jinjava;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import lombok.extern.slf4j.Slf4j;
import com.hubspot.jinjava.Jinjava;
import com.hubspot.jinjava.JinjavaConfig;
import com.hubspot.jinjava.lib.fn.ELFunctionDefinition;
import ru.mioasis.docx.document.docx.DocxDocument;
import ru.mioasis.docx.engine.pipeline.PipelineContext;
import ru.mioasis.docx.engine.pipeline.TagStrategy;

/**
 * Обработка условных операторов {% if %}, {% elif %}, {% else %}, {% endif %}.
 * 
 * Выполняется ПОСЛЕ JinjavaStrategy (приоритет 7 vs 6), чтобы:
 * 1. Нормализовать разбитые Word'ом теги if/elif/else/endif
 * 2. Извлечь блочные теги из параграфов
 * 3. Зарегистрировать кастомные фильтры: eq, ne, gt, lt, ge, le, &&, ||
 * 
 * Поддерживаемые операторы сравнения:
 *   Символьные: ==, !=, <, >, <=, >=
 *   Аббревиатуры: eq, ne, gt, lt, ge, le
 * 
 * Поддерживаемые логические операторы:
 *   Символьные: &&, ||
 *   Слова: and, or
 * 
 * Пример использования:
 *   {% if number le 2 %}
 *     {{value}} named number is less than or equal to 2.
 *   {% elif number ge 4 %}
 *     {{value}} named number is less than or equal to 4.
 *   {% else %}
 *     {{value}} named number is greater than 6.
 *   {% endif %}
 */
@Slf4j
public class ConditionStatementStrategy implements TagStrategy {

    /** Паттерн параграфа DOCX: <w:p ...>...</w:p> */
    private static final Pattern DOCX_PARA_PATTERN = Pattern.compile(
        "(<w:p[^>]*>)(.*?)(</w:p>)", Pattern.DOTALL
    );

    /** Паттерн строки таблицы DOCX: <w:tr ...>...</w:tr> */
    private static final Pattern DOCX_TABLE_ROW_PATTERN = Pattern.compile(
        "<w:tr[^>]*>.*?</w:tr>", Pattern.DOTALL
    );

    /** Паттерн текстового элемента DOCX: <w:t ...>текст</w:t> */
    private static final Pattern DOCX_TEXT_PATTERN = Pattern.compile(
        "<w:t[^>]*>(.*?)</w:t>", Pattern.DOTALL
    );

    /** Блочные теги, которые нужно извлекать из параграфов */
    private static final String[] BLOCK_TAGS = {
        "{% if", "{%- if",
        "{% elif", "{%- elif",
        "{% else", "{%- else",
        "{% endif", "{%- endif"
    };

    private Jinjava jinjava;

    public ConditionStatementStrategy() {
        this.jinjava = createJinjava();
    }

    /**
     * Создаёт Jinjava с кастомными фильтрами для условных операторов.
     */
    private Jinjava createJinjava() {
        JinjavaConfig config = JinjavaConfig.newBuilder()
            .withTrimBlocks(true)
            .withLstripBlocks(true)
            .build();
        
        Jinjava jinjava = new Jinjava(config);
        
        // Регистрируем кастомные фильтры
        registerCustomFilters(jinjava);
        
        return jinjava;
    }

    /**
     * Регистрирует кастомные фильтры:
     * - Сравнения: eq, ne, gt, lt, ge, le
     * - Логические: &&, ||
     */
    private void registerCustomFilters(Jinjava jinjava) {
        try {
            // Регистрируем кастомные фильтры через ELFunctionDefinition с Method
            jinjava.getGlobalContext().registerFunction(
                new ELFunctionDefinition("", "eq", this.getClass().getMethod("eq", Object.class, Object.class)));
            jinjava.getGlobalContext().registerFunction(
                new ELFunctionDefinition("", "ne", this.getClass().getMethod("ne", Object.class, Object.class)));
            jinjava.getGlobalContext().registerFunction(
                new ELFunctionDefinition("", "gt", this.getClass().getMethod("gt", Object.class, Object.class)));
            jinjava.getGlobalContext().registerFunction(
                new ELFunctionDefinition("", "lt", this.getClass().getMethod("lt", Object.class, Object.class)));
            jinjava.getGlobalContext().registerFunction(
                new ELFunctionDefinition("", "ge", this.getClass().getMethod("ge", Object.class, Object.class)));
            jinjava.getGlobalContext().registerFunction(
                new ELFunctionDefinition("", "le", this.getClass().getMethod("le", Object.class, Object.class)));
            jinjava.getGlobalContext().registerFunction(
                new ELFunctionDefinition("", "and", this.getClass().getMethod("and", Object.class, Object.class)));
            jinjava.getGlobalContext().registerFunction(
                new ELFunctionDefinition("", "or", this.getClass().getMethod("or", Object.class, Object.class)));
            
            log.debug("Registered custom filters: eq, ne, gt, lt, ge, le, and, or");
        } catch (NoSuchMethodException e) {
            log.error("Failed to register custom filters", e);
        }
    }
    
    /**
     * Фильтр сравнения: eq
     */
    private Object eq(Object a, Object b) {
        return compare(a, b, "eq");
    }
    
    /**
     * Фильтр сравнения: ne
     */
    private Object ne(Object a, Object b) {
        return compare(a, b, "ne");
    }
    
    /**
     * Фильтр сравнения: gt
     */
    private Object gt(Object a, Object b) {
        return compare(a, b, "gt");
    }
    
    /**
     * Фильтр сравнения: lt
     */
    private Object lt(Object a, Object b) {
        return compare(a, b, "lt");
    }
    
    /**
     * Фильтр сравнения: ge
     */
    private Object ge(Object a, Object b) {
        return compare(a, b, "ge");
    }
    
    /**
     * Фильтр сравнения: le
     */
    private Object le(Object a, Object b) {
        return compare(a, b, "le");
    }
    
    /**
     * Логическое AND.
     */
    private Object and(Object a, Object b) {
        return toBoolean(a) && toBoolean(b);
    }
    
    /**
     * Логическое OR.
     */
    private Object or(Object a, Object b) {
        return toBoolean(a) || toBoolean(b);
    }

    /**
     * Выполняет сравнение двух значений.
     */
    private Object compare(Object a, Object b, String op) {
        try {
            Comparable valA = toComparable(a);
            Comparable valB = toComparable(b);
            
            int result = valA.compareTo(valB);
            
            return switch (op) {
                case "eq" -> result == 0;
                case "ne" -> result != 0;
                case "gt" -> result > 0;
                case "lt" -> result < 0;
                case "ge" -> result >= 0;
                case "le" -> result <= 0;
                default -> false;
            };
        } catch (Exception e) {
            log.warn("Comparison failed: {} {} {}", a, op, b, e);
            return false;
        }
    }

    /**
     * Преобразует объект в Comparable.
     */
    private Comparable toComparable(Object obj) {
        if (obj == null) {
            return null;
        }
        
        if (obj instanceof Number) {
            return ((Number) obj).doubleValue();
        }
        
        if (obj instanceof String) {
            // Пробуем преобразовать строку в число
            try {
                return Double.parseDouble((String) obj);
            } catch (NumberFormatException e) {
                // Если не число, возвращаем строку
                return (String) obj;
            }
        }
        
        return obj.toString();
    }

    /**
     * Преобразует объект в boolean.
     */
    private boolean toBoolean(Object obj) {
        if (obj == null) {
            return false;
        }
        if (obj instanceof Boolean) {
            return (Boolean) obj;
        }
        if (obj instanceof Number) {
            return ((Number) obj).doubleValue() != 0;
        }
        return !obj.toString().isEmpty();
    }

    @Override
    public void process(PipelineContext context) {
        log.debug("Processing condition statements...");

        if (context.getFormat() == PipelineContext.DocumentFormat.DOCX) {
            processDocx(context);
        }
    }

    @Override
    public int getPriority() {
        return 10; // Перед JinjavaStrategy (11)
    }

    // ==================== DOCX ====================

    private void processDocx(PipelineContext context) {
        DocxDocument docxDoc = (DocxDocument) context.getDocument();
        if (docxDoc == null) {
            log.warn("DOCX document is null, skipping condition processing");
            return;
        }

        try {
            // 1. Сериализуем XWPFDocument в байты
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            docxDoc.getRawDocument().write(baos);
            byte[] zipBytes = baos.toByteArray();

            // 2. Обрабатываем все XML-файлы в ZIP
            byte[] result = processZipEntries(zipBytes, context.getData(), this::processDocxXml);

            // 3. Перезагружаем документ
            docxDoc.reloadFromBytes(result);

            log.debug("DOCX condition statements processed");
        } catch (Exception e) {
            log.error("Failed to process DOCX with condition statements", e);
        }
    }

    /**
     * Обрабатывает один XML-файл из DOCX (document.xml, header*.xml, footer*.xml).
     */
    private String processDocxXml(String xml, Map<String, Object> data) {
        // Нормализуем разбитые теги
        xml = normalizeDocxParagraphs(xml);
        // Извлекаем блочные теги из параграфов
        xml = unwrapBlockTagsFromParagraphs(xml);
        // Извлекаем блочные теги из строк таблиц
        xml = unwrapBlockTagsFromTableRows(xml);
        // НЕ рендерим здесь — рендеринг делает JinjavaStrategy
        return xml;
    }

    // ==================== Нормализация DOCX ====================

    /**
     * Нормализует разбитые Word'ом теги в параграфах DOCX.
     */
    private String normalizeDocxParagraphs(String xml) {
        Matcher m = DOCX_PARA_PATTERN.matcher(xml);
        StringBuffer result = new StringBuffer();

        while (m.find()) {
            String paraOpen = m.group(1);
            String paraContent = m.group(2);
            String paraClose = m.group(3);
            String originalPara = m.group(0);

            // Собираем весь текст из <w:t> тегов
            String fullText = extractText(paraContent, DOCX_TEXT_PATTERN);

            if (fullText.contains("{% if") || fullText.contains("{% elif") || 
                fullText.contains("{% else") || fullText.contains("{% endif")) {
                // Параграф содержит условные теги — объединяем runs в один
                String pPr = extractFirstMatch(paraContent, "<w:pPr[^>]*>.*?</w:pPr>");
                String rPr = extractFirstMatch(paraContent, "<w:rPr[^>]*>.*?</w:rPr>");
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

    /**
     * Извлекает блочные теги {% if %}, {% elif %}, {% else %}, {% endif %} из параграфов DOCX.
     */
    private String unwrapBlockTagsFromParagraphs(String xml) {
        Matcher m = DOCX_PARA_PATTERN.matcher(xml);
        StringBuffer result = new StringBuffer();

        while (m.find()) {
            String paraContent = m.group(2);
            String originalPara = m.group(0);

            // Собираем текст
            String fullText = extractText(paraContent, DOCX_TEXT_PATTERN).trim();

            // Если параграф состоит только из блочных тегов — извлекаем их
            if (!fullText.isEmpty() && isOnlyBlockTags(fullText)) {
                m.appendReplacement(result, Matcher.quoteReplacement(fullText));
            } else {
                m.appendReplacement(result, Matcher.quoteReplacement(originalPara));
            }
        }
        m.appendTail(result);
        return result.toString();
    }

    /**
     * Извлекает блочные теги {% if %}, {% elif %}, {% else %}, {% endif %} из строк таблиц DOCX.
     */
    private String unwrapBlockTagsFromTableRows(String xml) {
        Matcher m = DOCX_TABLE_ROW_PATTERN.matcher(xml);
        StringBuffer result = new StringBuffer();

        while (m.find()) {
            String rowXml = m.group(0);

            // Извлекаем весь текст из строки
            String textFromTags = extractText(rowXml, DOCX_TEXT_PATTERN);
            String rawText = rowXml.replaceAll("<[^>]+>", "").trim();
            String fullText = (textFromTags + " " + rawText).trim();

            // Случай 1: вся строка состоит только из блочных тегов
            if (!fullText.isEmpty() && isOnlyBlockTags(fullText)) {
                m.appendReplacement(result, Matcher.quoteReplacement(rawText));
                continue;
            }

            // Случай 2: в строке есть условные теги — извлекаем их наружу
            if (textFromTags.contains("{% if") || textFromTags.contains("{% elif") || 
                textFromTags.contains("{% else") || textFromTags.contains("{% endif")) {
                String modifiedRow = extractConditionTags(rowXml, textFromTags);
                if (modifiedRow != null) {
                    m.appendReplacement(result, Matcher.quoteReplacement(modifiedRow));
                    continue;
                }
            }

            // Не подходит ни под один случай — оставляем как есть
            m.appendReplacement(result, Matcher.quoteReplacement(rowXml));
        }
        m.appendTail(result);
        return result.toString();
    }

    /**
     * Извлекает условные теги {% if %}, {% elif %}, {% else %}, {% endif %} из текста внутри <w:t> элементов
     * строки таблицы и размещает их снаружи <w:tr>.
     */
    private String extractConditionTags(String rowXml, String textFromTags) {
        Pattern blockTagPattern = Pattern.compile("\\{%.*?%\\}", Pattern.DOTALL);
        Matcher tagMatcher = blockTagPattern.matcher(textFromTags);

        List<String> conditionTags = new ArrayList<>();
        while (tagMatcher.find()) {
            String tag = tagMatcher.group();
            if (tag.startsWith("{% if") || tag.startsWith("{%- if") ||
                tag.startsWith("{% elif") || tag.startsWith("{%- elif") ||
                tag.startsWith("{% else") || tag.startsWith("{%- else") ||
                tag.startsWith("{% endif") || tag.startsWith("{%- endif")) {
                conditionTags.add(tag);
            }
        }

        if (conditionTags.isEmpty()) {
            return null;
        }

        // Удаляем теги из текста внутри <w:t> элементов
        String modifiedRow = rowXml;
        for (String tag : conditionTags) {
            modifiedRow = modifiedRow.replace(tag, "");
        }

        // Если после удаления тегов строка стала пустой — выводим только теги
        String remainingText = extractText(modifiedRow, DOCX_TEXT_PATTERN).trim();
        if (remainingText.isEmpty()) {
            return String.join("\n", conditionTags);
        }

        // Размещаем теги снаружи <w:tr>
        return String.join("\n", conditionTags) + "\n" + modifiedRow + "\n";
    }

    // ==================== Jinjava рендеринг ====================

    private String renderJinjava(String xml, Map<String, Object> data) {
        try {
            return jinjava.render(xml, data);
        } catch (Exception e) {
            log.error("Jinjava rendering failed, keeping original XML", e);
            return xml;
        }
    }

    // ==================== ZIP утилиты ====================

    /**
     * Обрабатывает XML-файлы внутри ZIP-архива.
     */
    private byte[] processZipEntries(byte[] zipBytes, Map<String, Object> data,
            java.util.function.BiFunction<String, Map<String, Object>, String> processor) throws IOException {

        // Читаем все записи из ZIP
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entries.put(entry.getName(), zis.readAllBytes());
            }
        }

        // Обрабатываем XML-файлы, которые могут содержать шаблонные теги
        for (String key : new ArrayList<>(entries.keySet())) {
            if (shouldProcessXml(key)) {
                String xml = new String(entries.get(key), StandardCharsets.UTF_8);
                // Проверяем, есть ли в файле шаблонные теги
                if (xml.contains("{{") || xml.contains("{%")) {
                    xml = processor.apply(xml, data);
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
     * Находит первое совпадение с regex и возвращает его, или пустую строку.
     */
    private String extractFirstMatch(String input, String regex) {
        Pattern p = Pattern.compile(regex, Pattern.DOTALL);
        Matcher m = p.matcher(input);
        return m.find() ? m.group(0) : "";
    }

    /**
     * Проверяет, состоит ли текст только из блочных тегов {% ... %}.
     */
    private boolean isOnlyBlockTags(String text) {
        String remaining = text.replaceAll("\\{%.*?%\\}", "").trim();
        return !text.isEmpty() && remaining.isEmpty();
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
