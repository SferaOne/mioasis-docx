package ru.mioasis.docx.engine.tag.jinjava;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import lombok.extern.slf4j.Slf4j;
import ru.mioasis.docx.document.docx.DocxDocument;
import ru.mioasis.docx.engine.pipeline.PipelineContext;
import ru.mioasis.docx.engine.pipeline.TagStrategy;

/**
 * Обработка операторов выбора {% switch %}, {% case %}, {% default %}, {% endswitch %}.
 * 
 * Выполняется ПЕРЕД JinjavaStrategy (приоритет 9 vs 12), чтобы:
 * 1. Нормализовать разбитые Word'ом теги switch/case/default/endswitch
 * 2. Трансформировать их в эквивалентные if/elif/else/endif
 * 3. Передать результат в JinjavaStrategy для рендеринга
 * 
 * Поддерживаемый синтаксис:
 *   {% switch(value) %}
 *     {% case 25 %}
 *       {{value_1}}
 *     {% case "success" %}
 *       {{value_2}}
 *     {% default %}
 *       {{value_3}}
 *   {% endswitch %}
 * 
 * После трансформации:
 *   {% if value == 25 %}
 *     {{value_1}}
 *   {% elif value == "success" %}
 *     {{value_2}}
 *   {% else %}
 *     {{value_3}}
 *   {% endif %}
 */
@Slf4j
public class ChoiceStatementStrategy implements TagStrategy {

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

    @Override
    public void process(PipelineContext context) {
        log.debug("Processing choice statements...");

        if (context.getFormat() == PipelineContext.DocumentFormat.DOCX) {
            processDocx(context);
        }
    }

    @Override
    public int getPriority() {
        return 9; // Перед JinjavaStrategy (12)
    }

    // ==================== DOCX ====================

    private void processDocx(PipelineContext context) {
        DocxDocument docxDoc = (DocxDocument) context.getDocument();
        if (docxDoc == null) {
            log.warn("DOCX document is null, skipping choice processing");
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

            log.debug("DOCX choice statements processed");
        } catch (Exception e) {
            log.error("Failed to process DOCX with choice statements", e);
        }
    }

    /**
     * Обрабатывает один XML-файл из DOCX (document.xml, header*.xml, footer*.xml).
     */
    private String processDocxXml(String xml, Map<String, Object> data) {
        log.debug("processDocxXml: input length={}", xml.length());
        
        // Нормализуем разбитые теги
        xml = normalizeDocxParagraphs(xml);
        log.debug("processDocxXml: after normalizeDocxParagraphs length={}", xml.length());
        
        // Извлекаем блочные теги из параграфов
        xml = unwrapBlockTagsFromParagraphs(xml);
        log.debug("processDocxXml: after unwrapBlockTagsFromParagraphs length={}", xml.length());
        
        // Извлекаем блочные теги из строк таблиц
        xml = unwrapBlockTagsFromTableRows(xml);
        log.debug("processDocxXml: after unwrapBlockTagsFromTableRows length={}", xml.length());
        
        // Трансформируем switch/case в if/elif/else
        xml = transformSwitchToIf(xml);
        
        log.debug("processDocxXml: final length={}", xml.length());
        
        // НЕ рендерим здесь — рендеринг делает JinjavaStrategy
        return xml;
    }

    // ==================== Нормализация DOCX ====================

    /**
     * Нормализует разбитые Word'ом теги в параграфах DOCX.
     */
    private String normalizeDocxParagraphs(String xml) {
        Matcher m = DOCX_PARA_PATTERN.matcher(xml);
        StringBuilder result = new StringBuilder();
        int paraCount = 0;
        int switchParaCount = 0;

        while (m.find()) {
            paraCount++;
            String paraOpen = m.group(1);
            String paraContent = m.group(2);
            String paraClose = m.group(3);
            String originalPara = m.group(0);

            // Собираем весь текст из <w:t> тегов
            String fullText = extractText(paraContent, DOCX_TEXT_PATTERN);

            if (fullText.contains("{% switch") || fullText.contains("{%switch") ||
                fullText.contains("{% case") || fullText.contains("{%case") ||
                fullText.contains("{% default") || fullText.contains("{%default") ||
                fullText.contains("{% endswitch") || fullText.contains("{%endswitch")) {
                switchParaCount++;
                log.debug("normalizeDocxParagraphs: para #{} contains switch tags, text='{}'", paraCount, fullText.substring(0, Math.min(200, fullText.length())));
                // Параграф содержит switch-теги — объединяем runs в один
                String pPr = extractFirstMatch(paraContent, "<w:pPr[^>]*>.*?</w:pPr>");
                String rPr = extractFirstMatch(paraContent, "<w:rPr[^>]*>.*?</w:rPr>");
                String encodedText = encodeXml(fullText);

                String newPara = paraOpen + pPr +
                    "<w:r>" + rPr +
                    "<w:t xml:space=\"preserve\">" + encodedText + "</w:t>" +
                    "</w:r>" + paraClose;

                result.append(newPara);
            } else {
                result.append(originalPara);
            }
        }
        log.debug("normalizeDocxParagraphs: total paras={}, paras with switch tags={}", paraCount, switchParaCount);
        return result.toString();
    }

    /**
     * Извлекает блочные теги {% switch %}, {% case %}, {% default %}, {% endswitch %} из параграфов DOCX.
     * Выводит теги внутри скрытого параграфа (<w:vanish>), чтобы сохранить валидность XML.
     */
    private String unwrapBlockTagsFromParagraphs(String xml) {
        Matcher m = DOCX_PARA_PATTERN.matcher(xml);
        StringBuilder result = new StringBuilder();
        int paraCount = 0;
        int hiddenCount = 0;

        while (m.find()) {
            paraCount++;
            String paraContent = m.group(2);
            String originalPara = m.group(0);

            // Собираем текст
            String fullText = extractText(paraContent, DOCX_TEXT_PATTERN).trim();

            // Если параграф состоит только из блочных тегов — извлекаем их в скрытый параграф
            if (!fullText.isEmpty() && isOnlySwitchTags(fullText)) {
                hiddenCount++;
                String pPr = extractFirstMatch(paraContent, "<w:pPr[^>]*>.*?</w:pPr>");
                // Всегда добавляем DOCX namespace — это гарантирует валидность XML
                String hiddenPara = "<w:p" + DOCX_NS + ">" + pPr +
                    "<w:r><w:vanish/></w:r>" +
                    "<w:r><w:t xml:space=\"preserve\">" + encodeXml(fullText) + "</w:t></w:r>" +
                    "</w:p>";
                result.append(hiddenPara);
            } else {
                result.append(originalPara);
            }
        }
        log.debug("unwrapBlockTagsFromParagraphs: total paras={}, paras converted to hidden={}", paraCount, hiddenCount);
        return result.toString();
    }

    /**
     * Извлекает блочные теги {% switch %}, {% case %}, {% default %}, {% endswitch %} из строк таблиц DOCX.
     * Размещает теги в скрытом параграфе (<w:vanish>) внутри строки таблицы,
     * чтобы сохранить валидность XML-структуры.
     */
    private String unwrapBlockTagsFromTableRows(String xml) {
        Matcher m = DOCX_TABLE_ROW_PATTERN.matcher(xml);
        StringBuilder result = new StringBuilder();
        int rowTotal = 0;
        int rowProcessed = 0;
        int rowSkipped = 0;

        while (m.find()) {
            rowTotal++;
            String rowXml = m.group(0);

            // Извлекаем весь текст из строки
            String textFromTags = extractText(rowXml, DOCX_TEXT_PATTERN);

            // Если в строке есть switch-теги — извлекаем их в скрытый параграф
            if (textFromTags.contains("{% switch") || textFromTags.contains("{%switch") ||
                textFromTags.contains("{% case") || textFromTags.contains("{%case") ||
                textFromTags.contains("{% default") || textFromTags.contains("{%default") ||
                textFromTags.contains("{% endswitch") || textFromTags.contains("{%endswitch")) {
                log.debug("unwrapBlockTagsFromTableRows: row #{} has switch tags, text='{}'", rowTotal, textFromTags.replace("\n", "\n").substring(0, Math.min(100, textFromTags.length())));
                String modifiedRow = extractSwitchTags(rowXml, textFromTags);
                if (modifiedRow != null) {
                    m.appendReplacement(result, Matcher.quoteReplacement(modifiedRow));
                    rowProcessed++;
                } else {
                    log.warn("unwrapBlockTagsFromTableRows: extractSwitchTags returned null for row #{}, keeping original row", rowTotal);
                    // Fallback: оставляем строку как есть, чтобы не потерять содержимое
                    m.appendReplacement(result, Matcher.quoteReplacement(rowXml));
                    rowProcessed++;
                }
                continue;
            }

            // Не подходит ни под один случай — оставляем как есть
            m.appendReplacement(result, Matcher.quoteReplacement(rowXml));
            rowSkipped++;
        }
        m.appendTail(result);

        log.debug("unwrapBlockTagsFromTableRows: total={}, processed={}, skipped={}, resultLength={}", rowTotal, rowProcessed, rowSkipped, result.length());
        return result.toString();
    }

    /**
     * Извлекает switch-теги {% switch %}, {% case %}, {% default %}, {% endswitch %} из текста внутри <w:t> элементов
     * строки таблицы и размещает их в скрытом параграфе внутри <w:tr>.
     * Возвращает модифицированную строку таблицы с добавленным скрытым параграфом.
     */
    private String extractSwitchTags(String rowXml, String textFromTags) {
        Pattern blockTagPattern = Pattern.compile("\\{%.*?%\\}", Pattern.DOTALL);
        Matcher tagMatcher = blockTagPattern.matcher(textFromTags);

        List<String> switchTags = new ArrayList<>();
        while (tagMatcher.find()) {
            String tag = tagMatcher.group();
            if (tag.startsWith("{% switch") || tag.startsWith("{%- switch") ||
                tag.startsWith("{% case") || tag.startsWith("{%- case") ||
                tag.startsWith("{% default") || tag.startsWith("{%- default") ||
                tag.startsWith("{% endswitch") || tag.startsWith("{%- endswitch")) {
                switchTags.add(tag);
            }
        }

        if (switchTags.isEmpty()) {
            return null;
        }

        // Удаляем теги из текста внутри <w:t> элементов
        String modifiedRow = rowXml;
        for (String tag : switchTags) {
            modifiedRow = modifiedRow.replace(tag, "");
        }

        // Формируем скрытый параграф с тегами
        String encodedTags = encodeXml(String.join(" ", switchTags));
        // Всегда добавляем DOCX namespace — это гарантирует валидность XML
        String hiddenPara = "<w:p" + DOCX_NS + "><w:r><w:vanish/></w:r>" +
            "<w:r><w:t xml:space=\"preserve\">" + encodedTags + "</w:t></w:r></w:p>";

        // Если после удаления тегов строка пуста — выводим только скрытый параграф
        String remainingText = extractText(modifiedRow, DOCX_TEXT_PATTERN).trim();
        if (remainingText.isEmpty() && !modifiedRow.contains("<w:t")) {
            return hiddenPara;
        }

        // Размещаем теги в скрытом параграфе внутри <w:tr>
        return modifiedRow + hiddenPara;
    }

    // ==================== Трансформация switch/case в if/elif/else ====================

    /**
     * Трансформирует {% switch %}...{% endswitch %} в {% if %}...{% endif %}.
     * Для каждого switch-блока извлекает тело и трансформирует через transformSwitchBody.
     */
    private String transformSwitchToIf(String xml) {
        log.debug("Starting switch transformation on XML length: {}", xml.length());

        // Поддерживаем оба варианта: {% switch value %}, {% switch(value) %}, {% switch value %}
        Pattern switchPattern = Pattern.compile("\\{%\\s*switch\\s*\\(?\\s*(.+?)\\s*\\)?\\s*%\\}", Pattern.DOTALL);
        Pattern endswitchPattern = Pattern.compile("\\{%\\s*endswitch\\s*%\\}", Pattern.DOTALL);

        Matcher switchMatcher = switchPattern.matcher(xml);
        StringBuilder result = new StringBuilder();
        int switchCount = 0;

        // Логгирование для отладки: ищем switch-теги в XML
        boolean hasSwitchTag = xml.contains("{% switch") || xml.contains("{%- switch");
        log.debug("XML contains '{{% switch': {}", hasSwitchTag);
        if (!hasSwitchTag) {
            log.debug("XML snippet (first 1000 chars): {}", xml.substring(0, Math.min(1000, xml.length())));
        } else {
            // Показать, как именно switch-теги выглядят в XML
            int switchIdx = xml.indexOf("{% switch");
            if (switchIdx == -1) switchIdx = xml.indexOf("{%- switch");
            int start = Math.max(0, switchIdx - 50);
            int end = Math.min(xml.length(), switchIdx + 200);
            log.debug("XML context around switch: '{}'", xml.substring(start, end));
        }

        while (switchMatcher.find()) {
            switchCount++;
            String switchVar = switchMatcher.group(1).trim();
            int switchEnd = switchMatcher.end();

            log.debug("Switch #{}: found switch tag with var='{}', end={}", switchCount, switchVar, switchEnd);

            // Ищем соответствующий endswitch
            Matcher endswitchMatcher = endswitchPattern.matcher(xml);
            endswitchMatcher.region(switchEnd, xml.length());

            if (!endswitchMatcher.find()) {
                log.warn("No endswitch found for switch at position {}", switchMatcher.start());
                result.append(switchMatcher.group(0));
                continue;
            }

            // Извлекаем body между switch и endswitch
            int bodyEnd = endswitchMatcher.start();
            String body = xml.substring(switchEnd, bodyEnd);
            log.debug("Switch #{}: body length={}, content='{}'", switchCount, body.length(), body.replace("\n", "\n").substring(0, Math.min(200, body.length())));

            // Трансформируем body в if/elif/else
            String transformedBody = transformSwitchBody(body, switchVar);

            log.debug("Switch #{}: transformedBody length={}", switchCount, transformedBody.length());

            // Заменяем ВЕСЬ блок: от switch до endswitch (включительно)
            switchMatcher.appendReplacement(result, Matcher.quoteReplacement(transformedBody));

            log.debug("Switch #{}: replaced {} chars with {} chars", switchCount, bodyEnd - switchMatcher.start(), transformedBody.length());
        }
        switchMatcher.appendTail(result);

        if (switchCount == 0) {
            log.debug("No switch blocks found in XML");
        } else {
            log.debug("Transformed {} switch blocks", switchCount);
        }

        return result.toString();
    }

    /**
     * Трансформирует тело switch в if/elif/else.
     * Извлекает case значения и контент внутри каждого case блока.
     */
    private String transformSwitchBody(String body, String switchVar) {
        Pattern casePattern = Pattern.compile("\\{%\\s*case\\s+(.+?)%\\}", Pattern.DOTALL);
        Pattern defaultPattern = Pattern.compile("\\{%\\s*default\\s*%\\}", Pattern.DOTALL);

        List<String> caseValues = new ArrayList<>();
        List<String> caseContents = new ArrayList<>();
        String defaultContent = "";

        // Извлекаем case значения и позиции
        Matcher caseMatcher = casePattern.matcher(body);
        List<Integer> casePositions = new ArrayList<>();

        while (caseMatcher.find()) {
            caseValues.add(caseMatcher.group(1).trim());
            casePositions.add(caseMatcher.end());
        }

        // Для каждого case извлекаем контент от конца текущего case до начала следующего case/default
        for (int i = 0; i < caseValues.size(); i++) {
            int start = casePositions.get(i);

            // Ищем ближайший следующий case или default
            int nextCase = body.indexOf("{% case ", start);
            if (nextCase == -1) nextCase = body.indexOf("{%- case ", start);
            int nextDefault = body.indexOf("{% default ", start);
            if (nextDefault == -1) nextDefault = body.indexOf("{%- default ", start);

            int nextBlock;
            if (nextCase == -1 && nextDefault == -1) {
                nextBlock = body.length();
            } else if (nextCase == -1) {
                nextBlock = nextDefault;
            } else if (nextDefault == -1) {
                nextBlock = nextCase;
            } else {
                nextBlock = Math.min(nextCase, nextDefault);
            }

            String content = body.substring(start, nextBlock).trim();
            // Удаляем вложенные case/default теги из контента
            content = content.replaceAll("\\{%\\s*case\\s+.*?%\\}", "");
            content = content.replaceAll("\\{%\\s*default\\s*%\\}", "");
            caseContents.add(content);
        }

        // Извлекаем default блок (если есть)
        Matcher defaultMatcher = defaultPattern.matcher(body);
        if (defaultMatcher.find()) {
            defaultContent = body.substring(defaultMatcher.end()).trim();
            defaultContent = defaultContent.replaceAll("\\{%\\s*case\\s+.*?%\\}", "");
            defaultContent = defaultContent.replaceAll("\\{%\\s*default\\s*%\\}", "");
            log.debug("  Found default block");
        } else if (!caseValues.isEmpty()) {
            // Default = всё после последнего case
            int lastCaseEnd = casePositions.isEmpty() ? 0 : casePositions.get(casePositions.size() - 1);
            defaultContent = body.substring(lastCaseEnd).trim();
            defaultContent = defaultContent.replaceAll("\\{%\\s*case\\s+.*?%\\}", "");
            defaultContent = defaultContent.replaceAll("\\{%\\s*default\\s*%\\}", "");
        }

        // Трансформируем в if/elif/else
        StringBuilder transformed = new StringBuilder();

        // Первый case -> if
        if (!caseValues.isEmpty()) {
            transformed.append("{% if ").append(switchVar).append(" == ").append(caseValues.get(0)).append(" %}");
            if (!caseContents.isEmpty()) {
                transformed.append(caseContents.get(0));
            }
            log.debug("  Created if block for case: {}", caseValues.get(0));
        }

        // Остальные case -> elif
        for (int i = 1; i < caseValues.size(); i++) {
            transformed.append("{% elif ").append(switchVar).append(" == ").append(caseValues.get(i)).append(" %}");
            if (i < caseContents.size()) {
                transformed.append(caseContents.get(i));
            }
            log.debug("  Created elif block for case: {}", caseValues.get(i));
        }

        // Default -> else
        transformed.append("{% else %}");
        transformed.append(defaultContent);

        // Ровно один endif для всей конструкции if/elif/else
        transformed.append("{% endif %}");

        log.debug("  Created if/elif/else blocks ({} case + 1 else), final length: {}", caseValues.size(), transformed.length());

        return transformed.toString();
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

    /** DOCX namespace */
    private static final String DOCX_NS = " xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"";

    /**
     * Извлекает namespace-атрибуты (xmlns:w="...", w:rsidP="..." и т.д.)
     * из открывающего тега XML-элемента.
     * Если атрибуты не найдены, возвращает стандартный DOCX namespace.
     */
    private String extractNamespaceAttrs(String openTag) {
        Matcher m = Pattern.compile("<w:\\w+\\s+(.*?)>").matcher(openTag);
        if (m.find()) {
            return " " + m.group(1);
        }
        // Если у тега нет атрибутов — возвращаем стандартный DOCX namespace
        return DOCX_NS;
    }

    /**
     * Извлекает namespace-атрибуты из любой строки XML таблицы.
     * Ищет тег <w:tr> (строка таблицы) и извлекает его атрибуты.
     */
    private String extractNamespaceAttrsFromRow(String rowXml) {
        // Сначала ищем <w:tr> — корневой элемент строки таблицы
        Matcher m = Pattern.compile("<w:tr[^>]*>").matcher(rowXml);
        if (m.find()) {
            return extractNamespaceAttrs(m.group(0));
        }
        // Если не нашли — ищем первый <w:...>
        m = Pattern.compile("<w:\\w+[^>]*>").matcher(rowXml);
        if (m.find()) {
            return extractNamespaceAttrs(m.group(0));
        }
        return DOCX_NS;
    }


    /**
     * Возвращает стандартный DOCX namespace.
     */
    private String getDocxNamespace() {
        return DOCX_NS;
    }

    /**
     * Проверяет, состоит ли текст только из switch-тегов.
     */
    private boolean isOnlySwitchTags(String text) {
        String remaining = text.replaceAll("\\{%\\s*(switch|case|default|endswitch).*?%\\}", "").trim();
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
