package ru.mioasis.docx.engine.tag.jinjava;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import lombok.extern.slf4j.Slf4j;
import com.hubspot.jinjava.Jinjava;
import com.hubspot.jinjava.JinjavaConfig;
import com.hubspot.jinjava.interpret.RenderResult;
import com.hubspot.jinjava.interpret.TemplateError;
import ru.mioasis.docx.document.docx.DocxDocument;
import ru.mioasis.docx.engine.pipeline.EngineError;
import ru.mioasis.docx.engine.pipeline.ErrorMessages;
import ru.mioasis.docx.engine.pipeline.PipelineContext;
import ru.mioasis.docx.engine.pipeline.TagStrategy;
import ru.mioasis.docx.engine.utils.DocxXmlUtils;

/**
 * Стратегия обработки шаблонных тегов с помощью библиотеки Jinjava.
 * 
 * Работает на уровне сырого XML внутри DOCX (ZIP-архива):
 * 1. Сериализует документ (XWPFDocument) в байты
 * 2. Распаковывает XML-файлы из ZIP
 * 3. Нормализует разбитые Word'ом теги (объединяет текст из смежных <w:t>)
 * 4. Извлекает блочные теги {% ... %} из параграфов (чтобы jinjava мог
 *    повторять XML-параграфы в цикле for)
 * 5. Экранирует {%fn ... %} блоки (чтобы Jinjava не пыталась их парсить)
 * 6. Рендерит через Jinjava: {{ var }}, {% for %}, {% if %} и т.д.
 * 7. Восстанавливает {%fn ... %} блоки
 * 8. Запаковывает обратно и перезагружает документ
 * 
 * Поддерживает стандартный синтаксис Jinja2:
 *   {{ variable }}            — подстановка переменной
 *   {{ object.property }}     — навигация по свойствам
 *   {% for x in items %}...{% endfor %} — цикл
 *   {% if condition %}...{% endif %}    — условие
 *   {% for x in items %}               — цикл повторяет XML-параграфы
 *     {{ x.name }}                       между for и endfor
 *   {% endfor %}
 * 
 * Экранирует {%fn ... %} блоки для последующей обработки ModifierStrategy (13).
 */
@Slf4j
public class JinjavaStrategy implements TagStrategy {

    /**
     * Паттерн параграфа DOCX: <w:p ...>...</w:p>.
     * Пробел после имени тега обязателен, чтобы не матчить <w:pPr>, <w:pStyle>
     * и самозакрывающиеся <w:p/>.
     */
    private static final Pattern DOCX_PARA_PATTERN = Pattern.compile(
        "(<w:p(?:\\s[^>]*)?>)(.*?)(</w:p>)", Pattern.DOTALL
    );

    /** Паттерн строки таблицы DOCX: <w:tr ...>...</w:tr> */
    private static final Pattern DOCX_TABLE_ROW_PATTERN = Pattern.compile(
        "<w:tr(?:\\s[^>]*)?>.*?</w:tr>", Pattern.DOTALL
    );

    /**
     * Паттерн текстового элемента DOCX: <w:t ...>текст</w:t>
     * Отступ после имени тега обязателен, чтобы не матчить <w:tabs>, <w:tc>, <w:tr>.
     */
    private static final Pattern DOCX_TEXT_PATTERN = Pattern.compile(
        "<w:t(?:\\s[^>]*)?>(.*?)</w:t>", Pattern.DOTALL
    );

    /** Экранирование '$' — Jinjava интерпретирует '$___...' как переменную */
    private static final String DOLLAR_ESCAPE = "_JINJAVA_DOLLAR_ESCAPE_X7K9_";

    /** Ссылка на список ошибок текущего контекста */
    private java.util.List<EngineError> currentErrors;

    /** Локализованные сообщения об ошибках */
    private ErrorMessages errorMessages;

    /** Jinjava для рендеринга (failOnUnknownTokens=false — рендеринг не прерывается) */
    private final Jinjava jinjava;

    /** Jinjava для обнаружения ошибок (failOnUnknownTokens=true — собирает ошибки) */
    private final Jinjava jinjavaStrict;

    public JinjavaStrategy() {
        JinjavaConfig renderConfig = JinjavaConfig.newBuilder()
            .withTrimBlocks(true)
            .withLstripBlocks(true)
            .withFailOnUnknownTokens(false)
            .build();
        this.jinjava = new Jinjava(renderConfig);

        JinjavaConfig strictConfig = JinjavaConfig.newBuilder()
            .withTrimBlocks(true)
            .withLstripBlocks(true)
            .withFailOnUnknownTokens(true)
            .build();
        this.jinjavaStrict = new Jinjava(strictConfig);
    }

    @Override
    public void process(PipelineContext context) {
        log.debug("Processing jinjava tags...");
        
        // Сохраняем ссылку на список ошибок для доступа из renderJinjava
        this.currentErrors = context.getErrors();
        this.errorMessages = new ErrorMessages(context.getErrorLanguage());

        if (context.getFormat() == PipelineContext.DocumentFormat.DOCX) {
            processDocx(context);
        }
    }

    @Override
    public int getPriority() {
        return 12; // После Modifier (11)
    }

    // ==================== DOCX ====================

    private void processDocx(PipelineContext context) {
        DocxDocument docxDoc = (DocxDocument) context.getDocument();
        if (docxDoc == null) {
            log.warn("DOCX document is null, skipping jinjava processing");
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

            log.debug("DOCX jinjava processed");
        } catch (Exception e) {
            log.error("Failed to process DOCX with jinjava", e);
            context.getErrors().add(new EngineError(
                EngineError.ErrorType.RENDERING,
                errorMessages.getFailedToProcessDocx(e.getMessage()),
                "DOCX",
                null,
                -1,
                null
            ));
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
        
        // Рендерим через jinjava
        xml = renderJinjava(xml, data);
        
        return xml;
    }

    // ==================== Нормализация DOCX ====================

    /**
     * Нормализует разбитые Word'ом теги в параграфах DOCX.
     * 
     * Word часто разбивает текст по разным <w:r> (run) элементам:
     * <w:r><w:t>{</w:t></w:r><w:r><w:t>{ name </w:t></w:r><w:r><w:t>}}</w:t></w:r>
     * 
     * В результате тег {{ name }} не находится jinjava.
     * 
     * Этот метод объединяет текст всех <w:t> в параграфе в один <w:r>,
     * если параграф содержит шаблонные теги ({{ или {%).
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

            if (fullText.contains("{{") || fullText.contains("{%")) {
                // Параграф содержит шаблонные теги — объединяем runs в один
                // Отступ после имени тега обязателен (не матчить <w:pPr> внутри <w:p> и т.п.);
                // pPr/rPr ищем с учётом самозакрывающейся формы <w:rPr/> — POI сериализует
                // пустые <w:rPr></w:rPr> именно так, и простой regex иначе принимает такой
                // элемент за открывающий и тянется до чужого </w:rPr>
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

    /**
     * Извлекает блочные теги {% ... %} из параграфов DOCX.
     * 
     * Если параграф содержит ТОЛЬКО блочные теги (например {% for %} или {% endfor %}),
     * то весь <w:p>...</w:p> заменяется на просто текст тега.
     * 
     * Это позволяет jinjava повторять XML-параграфы между {% for %} и {% endfor %},
     * вместо того чтобы теги были заперты внутри пустых параграфов.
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
     * Извлекает блочные теги {% ... %} из строк таблиц DOCX.
     *
     * Обрабатывает два случая:
     * 1. Вся строка состоит только из блочных тегов ({% for %} или {% endfor %})
     *    — строка заменяется на текст тега.
     * 2. В одной строке таблицы находятся {% for %} и {% endfor %} в разных ячейках
     *    — теги извлекаются из ячеек и размещаются снаружи <w:tr>, чтобы Jinjava
     *    повторял всю строку целиком, а не создавал дополнительные ячейки внутри строки.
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

            // Случай 2: в строке есть {% for %} и {% endfor %} в разных ячейках
            // (Jinjava не может корректно обработать цикл, охватывающий XML-структуру
            // между ячейками — нужно извлечь теги наружу)
            if (textFromTags.contains("{% for") && textFromTags.contains("{% endfor")) {
                String modifiedRow = extractRowLoopTags(rowXml, textFromTags);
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
     * Извлекает {% for ... %} и {% endfor %} из текста внутри <w:t> элементов
     * строки таблицы и размещает их снаружи <w:tr>.
     *
     * @return преобразованная строка с тегами снаружи, или null если теги не найдены
     */
    private String extractRowLoopTags(String rowXml, String textFromTags) {
        Pattern blockTagPattern = Pattern.compile("\\{%.*?%\\}", Pattern.DOTALL);
        Matcher tagMatcher = blockTagPattern.matcher(textFromTags);

        String forTag = null;
        String endforTag = null;
        while (tagMatcher.find()) {
            String tag = tagMatcher.group();
            if (tag.startsWith("{% for") || tag.startsWith("{%- for")) {
                forTag = tag;
            } else if (tag.startsWith("{% endfor") || tag.startsWith("{%- endfor")) {
                endforTag = tag;
            }
        }

        if (forTag == null || endforTag == null) {
            return null;
        }

        // Удаляем теги из текста внутри <w:t> элементов
        // Например: <w:t>{% for item in items %}{{item.name}}</w:t> → <w:t>{{item.name}}</w:t>
        String modifiedRow = rowXml
            .replace(forTag, "")
            .replace(endforTag, "");

        // Если после удаления тегов строка стала пустой — выводим только теги
        String remainingText = extractText(modifiedRow, DOCX_TEXT_PATTERN).trim();
        if (remainingText.isEmpty()) {
            return forTag + "\n" + endforTag;
        }

        // Размещаем теги снаружи <w:tr>
        return forTag + "\n" + modifiedRow + "\n" + endforTag;
    }

    // ==================== Jinjava рендеринг ====================

    private String renderJinjava(String xml, Map<String, Object> data) {
        // Экранируем '$' — Jinjava интерпретирует '$___modifierName' как переменную
        String escaped = xml.replace("$", DOLLAR_ESCAPE);

        try {
            // Проход 1: strict-рендеринг для сбора ошибок (результат отбрасывается)
            RenderResult strictResult = jinjavaStrict.renderForResult(escaped, data);
            if (currentErrors != null && strictResult.hasErrors()) {
                for (TemplateError tplError : strictResult.getErrors()) {
                    String source = extractSourceFromTemplateError(tplError);
                    int paraIndex = findParagraphIndexForError(xml, source);
                    String paraText = findParagraphTextForError(xml, source);

                    currentErrors.add(new EngineError(
                        EngineError.ErrorType.RENDERING,
                        errorMessages.getRenderErrorPrefix() + ": " + errorMessages.translateJinjavaError(tplError.getMessage()),
                        source,
                        null,
                        paraIndex,
                        paraText
                    ));
                }
            }

            // Проход 2: обычный рендеринг через renderForResult (не выбрасывает исключения)
            RenderResult renderResult = jinjava.renderForResult(escaped, data);
            String rendered = renderResult.getOutput();

            // Если рендеринг вернул null/пустую строку — возвращаем исходный XML
            if (rendered == null || rendered.isEmpty()) {
                log.warn("Jinjava returned empty output, keeping original XML");
                return xml;
            }

            // Восстанавливаем '$'
            return rendered.replace(DOLLAR_ESCAPE, "$");
        } catch (Exception e) {
            log.error("Jinjava rendering failed, keeping original XML", e);
            if (currentErrors != null) {
                String source = extractSourceFromErrorMessage(e.getMessage());
                int paraIndex = findParagraphIndexForError(xml, source);
                String paraText = findParagraphTextForError(xml, source);

                currentErrors.add(new EngineError(
                    EngineError.ErrorType.RENDERING,
                    errorMessages.getRenderErrorPrefix() + ": " + errorMessages.translateJinjavaError(e.getMessage()),
                    source,
                    null,
                    paraIndex,
                    paraText
                ));
            }
            return xml;
        }
    }
    
    /**
     * Пытается найти индекс параграфа, содержащего указанный источник (переменную/тег).
     */
    private int findParagraphIndexForError(String xml, String source) {
        if (source == null) return -1;
        
        Matcher m = DOCX_PARA_PATTERN.matcher(xml);
        int index = 0;
        while (m.find()) {
            String paraContent = m.group(0);
            String text = extractText(paraContent, DOCX_TEXT_PATTERN);
            // Ищем упоминание переменной в тексте параграфа
            if (text.contains("{{" + source + "}}") || text.contains("{{ " + source + " }}")
                || text.contains(source)) {
                return index;
            }
            index++;
        }
        return -1;
    }
    
    /**
     * Извлекает текст параграфа, содержащего указанный источник.
     */
    private String findParagraphTextForError(String xml, String source) {
        if (source == null) return null;
        
        Matcher m = DOCX_PARA_PATTERN.matcher(xml);
        while (m.find()) {
            String paraContent = m.group(0);
            String text = extractText(paraContent, DOCX_TEXT_PATTERN);
            if (text.contains("{{" + source + "}}") || text.contains("{{ " + source + " }}")
                || text.contains(source)) {
                return text.trim();
            }
        }
        return null;
    }
    
    /**
     * Пытается извлечь имя переменной из сообщения об ошибке Jinjava.
     */
    private String extractSourceFromErrorMessage(String message) {
        if (message == null) return null;
        
        // Паттерн: "Reference xxx is undefined" или "xxx is not defined"
        // Ищем имя переменной
        java.util.regex.Pattern refPattern = java.util.regex.Pattern.compile(
            "[Rr]eference\\s+(\\S+)\\s+is", java.util.regex.Pattern.DOTALL
        );
        java.util.regex.Matcher m = refPattern.matcher(message);
        if (m.find()) {
            return stripQuotes(m.group(1));
        }
        
        // Паттерн: "xxx has no such function"
        refPattern = java.util.regex.Pattern.compile(
            "(\\S+)\\s+has\\s+no\\s+such", java.util.regex.Pattern.DOTALL
        );
        m = refPattern.matcher(message);
        if (m.find()) {
            return stripQuotes(m.group(1));
        }

        // Паттерн: "Unknown token found: xxx" или "Unknown token: xxx"
        refPattern = java.util.regex.Pattern.compile(
            "Unknown\\s+token(?:\\s+found)?\\s*[:]?\\s*(\\S+)", java.util.regex.Pattern.DOTALL
        );
        m = refPattern.matcher(message);
        if (m.find()) {
            return stripQuotes(m.group(1));
        }
        
        return null;
    }

    /**
     * Извлекает имя источника ошибки из объекта TemplateError.
     * Сначала пытается использовать fieldName, затем парсит сообщение.
     */
    private String extractSourceFromTemplateError(TemplateError tplError) {
        if (tplError == null) return null;

        // fieldName часто содержит имя переменной для ошибок undefined token
        String fieldName = tplError.getFieldName();
        if (fieldName != null && !fieldName.isEmpty()) {
            return stripQuotes(fieldName);
        }

        // Пытаемся извлечь из сообщения
        return extractSourceFromErrorMessage(tplError.getMessage());
    }

    /**
     * Удаляет кавычки вокруг имени переменной.
     */
    private String stripQuotes(String s) {
        if (s == null) return null;
        s = s.trim();
        if ((s.startsWith("'") && s.endsWith("'")) ||
            (s.startsWith("\"") && s.endsWith("\""))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    // ==================== ZIP утилиты ====================

    /**
     * Обрабатывает XML-файлы внутри ZIP-архива.
     * 
     * @param zipBytes исходный ZIP как массив байт
     * @param data данные для jinjava
     * @param processor функция, обрабатывающая каждый XML-файл
     * @return новый ZIP с обработанными XML-файлами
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
