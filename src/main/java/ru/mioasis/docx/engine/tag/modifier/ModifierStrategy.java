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

/**
 * Стратегия обработки модификаторов $___modifier(args).
 * 
 * Модификаторы — это функции, которые преобразуют значения перед вставкой в документ.
 * 
 * Порядок выполнения:
 * 1. JinjavaStrategy (12) — рендеринг {{ var }}, {% for %}, {% if %}
 *    Заменяет {%fn modifier(args) %} → $___modifier(args)
 * 2. ModifierStrategy (13) — $___modifier(args) → результат
 * 
 * Поддерживаемые модификаторы:
 *   $___empty(value)               — если пусто, возвращает "Не указан"
 *   $___date("YYYY MMMM d", value) — форматирование даты
 *   $___coalesce(value, "")        — если пусто, возвращает default
 *   $___format(",.2f", value)      — форматирование числа
 *   $___join(list, ",")            — объединение списка
 *   $___hide(value)                — если пусто, возвращает пустую строку
 *   $___round(value, precision)    — округление числа
 *   $___capitalize(value)          — первая буква заглавная
 *   $___upper(value)               — верхний регистр
 *   $___lower(value)               — нижний регистр
 * 
 * JinjavaStrategy заменяет {%fn modifier({{arg}}) %} на $___modifier({{arg}}),
 * затем Jinjava рендерит {{arg}} в реальное значение.
 * ModifierStrategy обрабатывает $___modifier(value) по regexp.
 */
@Slf4j
public class ModifierStrategy implements TagStrategy {
    
    /** Паттерн модификатора: $___modifierName(args) */
    private static final Pattern FN_MODIFIER_PATTERN = Pattern.compile(
        "\\$___(\\w+)\\s*\\(", Pattern.DOTALL
    );
    
    private final ModifierRegistry registry;
    
    public ModifierStrategy() {
        this.registry = new ModifierRegistry();
    }
    
    @Override
    public void process(PipelineContext context) {
        log.debug("Processing modifiers...");
        
        if (context.getFormat() == PipelineContext.DocumentFormat.DOCX) {
            processDocx(context);
        }
    }
    
    @Override
    public int getPriority() {
        return 13; // После Jinjava (12) — аргументы {{...}} уже подставлены
    }
    
    // ==================== DOCX ====================
    
    private void processDocx(PipelineContext context) {
        DocxDocument docxDoc = (DocxDocument) context.getDocument();
        if (docxDoc == null) {
            log.warn("DOCX document is null, skipping modifier processing");
            return;
        }
        
        try {
            // 1. Сериализуем XWPFDocument в байты
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            docxDoc.getRawDocument().write(baos);
            byte[] zipBytes = baos.toByteArray();
            
            // 2. Обрабатываем XML-файлы в ZIP
            byte[] result = processZipEntries(zipBytes, context.getData(), this::processDocxXml);
            
            // 3. Перезагружаем документ
            docxDoc.reloadFromBytes(result);
            
            log.debug("DOCX modifiers processed");
        } catch (Exception e) {
            log.error("Failed to process DOCX with modifiers", e);
        }
    }
    
    /**
     * Обрабатывает один XML-файл из DOCX (document.xml, header*.xml, footer*.xml).
     * Применяет модификаторы $___modifier(args) к тексту.
     */
    private String processDocxXml(String xml, Map<String, Object> data) {
        return applyModifiers(xml, data);
    }
    
    // ==================== Применение модификаторов ====================
    
    /**
     * Применяет все модификаторы $___modifierName(args) к XML.
     * Ищет $___modifierName( и извлекает аргументы с учётом вложенных скобок.
     */
    private String applyModifiers(String xml, Map<String, Object> data) {
        log.debug("ModifierStrategy: processing XML, length={}", xml.length());
        
        // Проверяем, есть ли в XML $___
        int fnCount = 0;
        int idx = 0;
        while ((idx = xml.indexOf("$___", idx)) >= 0) {
            fnCount++;
            idx += 4;
        }
        log.debug("ModifierStrategy: found {} $___ modifier blocks in XML", fnCount);
        if (fnCount > 0 && log.isDebugEnabled()) {
            log.debug("ModifierStrategy: XML snippet around $___:");
            int snippetIdx = 0;
            for (int i = 0; i < Math.min(fnCount, 3); i++) {
                int start = xml.indexOf("$___", snippetIdx);
                if (start >= 0 && start < xml.length()) {
                    int snippetStart = Math.max(0, start - 20);
                    int snippetEnd = Math.min(xml.length(), start + 100);
                    log.debug("  Snippet {}: '{}'", i + 1, xml.substring(snippetStart, snippetEnd).replace("\n", "\n"));
                    snippetIdx = start + 1;
                }
            }
        }
        
        StringBuilder result = new StringBuilder();
        int lastEnd = 0;
        
        Matcher m = FN_MODIFIER_PATTERN.matcher(xml);
        int matchCount = 0;
        
        while (m.find()) {
            matchCount++;
            String modifierName = m.group(1);
            int tagStart = m.start();
            int openParenIdx = m.end() - 1; // индекс '('
            
            log.debug("ModifierStrategy #{}: found modifier '{}', tagStart={}", matchCount, modifierName, tagStart);
            
            // Добавляем текст до текущего тега
            result.append(xml.substring(lastEnd, tagStart));
            
            // Находим закрывающую ')' с учётом вложенности
            int closeParenIdx = findClosingParen(xml, openParenIdx);
            if (closeParenIdx < 0) {
                log.warn("Modifier #{} {}: no closing paren found, keeping original", matchCount, modifierName);
                result.append(xml.substring(tagStart));
                lastEnd = xml.length();
                break;
            }
            
            // Извлекаем аргументы
            String args = xml.substring(openParenIdx + 1, closeParenIdx);
            log.debug("Modifier #{} {}: args='{}'", matchCount, modifierName, args);
            
            // Вызываем модификатор
            Modifier modifier = registry.resolve(modifierName);
            String replacement;
            if (modifier != null) {
                try {
                    replacement = modifier.apply(args, data);
                    log.debug("Modifier #{} {}: result='{}'", matchCount, modifierName, replacement);
                } catch (Exception e) {
                    log.error("Modifier #{} {} failed: {}", matchCount, modifierName, e.getMessage(), e);
                    replacement = xml.substring(tagStart, closeParenIdx + 1);
                }
            } else {
                // Модификатор не найден — оставляем как есть
                log.warn("Modifier #{} {} not found in registry", matchCount, modifierName);
                replacement = xml.substring(tagStart, closeParenIdx + 1);
            }
            
            result.append(replacement);
            lastEnd = closeParenIdx + 1; // после ')'
        }
        
        log.debug("Processed {} modifiers", matchCount);
        
        // Добавляем остаток текста
        if (lastEnd < xml.length()) {
            result.append(xml.substring(lastEnd));
        }
        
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
        
        // Обрабатываем XML-файлы, которые могут содержать модификаторы
        for (String key : new ArrayList<>(entries.keySet())) {
            if (shouldProcessXml(key)) {
                String xml = new String(entries.get(key), StandardCharsets.UTF_8);
                // Проверяем, есть ли в файле модификаторы $___
                if (xml.contains("$___") && xml.contains("(")) {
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
}
