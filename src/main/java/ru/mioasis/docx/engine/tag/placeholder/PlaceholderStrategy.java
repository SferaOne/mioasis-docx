package ru.mioasis.docx.engine.tag.placeholder;

import java.util.*;
import java.util.regex.*;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.*;
import ru.mioasis.docx.document.docx.DocxDocument;
import ru.mioasis.docx.engine.pipeline.PipelineContext;
import ru.mioasis.docx.engine.pipeline.TagStrategy;

/**
 * Стратегия обработки placeholder тегов {{ variable }}.
 * Поддерживает вложенную навигацию: {{ user.name }}
 */
@Slf4j
public class PlaceholderStrategy implements TagStrategy {
    
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile(
        "\\{\\{\\s*([a-zA-Z0-9а-яА-яёЁ._-]+)\\s*\\}\\}",
        Pattern.MULTILINE
    );
    
    @Override
    public void process(PipelineContext context) {
        log.debug("Processing placeholders...");
        
        if (context.getFormat() == PipelineContext.DocumentFormat.DOCX) {
            processDocxPlaceholders(context);
        }
    }
    
    @Override
    public int getPriority() {
        return 5; // Placeholder обрабатывается последним
    }
    
    /**
     * Заменяет placeholder в DOCX документе
     */
    private void processDocxPlaceholders(PipelineContext context) {
        DocxDocument docxDoc = (DocxDocument) context.getDocument();
        if (docxDoc == null) {
            log.warn("DOCX document is null, skipping placeholder processing");
            return;
        }
        
        Map<String, Object> data = context.getData();
        
        // Заменяем в параграфах
        for (XWPFParagraph paragraph : docxDoc.getParagraphs()) {
            replaceInParagraph(paragraph, data);
        }
        
        // Заменяем в таблицах
        for (XWPFTable table : docxDoc.getTables()) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    for (XWPFParagraph paragraph : cell.getParagraphs()) {
                        replaceInParagraph(paragraph, data);
                    }
                }
            }
        }
        
        log.debug("DOCX placeholders processed");
    }
    
    /**
     * Заменяет placeholder в параграфе DOCX.
     * Word может разбивать тег {{ variable }} по разным ранам, поэтому
     * сначала агрегируем текст всех ранов, заменяем, потом записываем обратно.
     */
    private void replaceInParagraph(XWPFParagraph paragraph, Map<String, Object> data) {
        List<XWPFRun> runs = paragraph.getRuns();
        if (runs == null || runs.isEmpty()) {
            return;
        }
        
        // Агрегируем текст всех ранов
        StringBuilder fullText = new StringBuilder();
        for (XWPFRun run : runs) {
            String text = run.getText(0);
            fullText.append(text != null ? text : "");
        }
        
        String text = fullText.toString();
        if (!text.contains("{{")) {
            return;
        }
        
        // Заменяем placeholders в агрегированном тексте
        String newText = replacePlaceholdersInText(text, data);
        if (newText.equals(text)) {
            return;
        }
        
        // Записываем результат в первый ран, очищаем остальные
        runs.get(0).setText(newText, 0);
        for (int i = 1; i < runs.size(); i++) {
            runs.get(i).setText("", 0);
        }
    }
    
    /**
     * Заменяет все placeholder в текстовой строке
     */
    private String replacePlaceholdersInText(String text, Map<String, Object> data) {
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(text);
        StringBuffer result = new StringBuffer();
        
        while (matcher.find()) {
            String variable = matcher.group(1);
            Object value = getValue(data, variable);
            String replacement = value != null ? value.toString() : "";
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        
        return result.toString();
    }
    
    /**
     * Получает значение из контекста по пути (user.name -> data.get("user").get("name"))
     */
    @SuppressWarnings("unchecked")
    public static Object getValue(Map<String, Object> data, String path) {
        if (data == null || path == null || path.isEmpty()) {
            return null;
        }
        
        Object value = data;
        String[] keys = path.split("\\.");
        
        for (String key : keys) {
            if (value == null) {
                return null;
            }
            if (value instanceof Map) {
                value = ((Map<String, Object>) value).get(key);
            } else {
                return null;
            }
        }
        
        return value;
    }
}
