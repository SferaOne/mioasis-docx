package ru.mioasis.docx.engine.tag.html;

import java.util.*;
import java.util.regex.*;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.*;
import ru.mioasis.docx.document.docx.DocxDocument;
import ru.mioasis.docx.engine.pipeline.PipelineContext;
import ru.mioasis.docx.engine.pipeline.TagStrategy;
import ru.mioasis.docx.engine.utils.HtmlToXwpf;

/**
 * Стратегия обработки html тегов:
 * - {{html variable }} - вставка HTML-контента из переменной с сохранением форматирования
 *
 * В отличие от MarkdownStrategy, HTML не требует конвертации — он сразу
 * передаётся в HtmlToXwpf для вставки в DOCX с сохранением стилей.
 */
@Slf4j
public class HtmlStrategy implements TagStrategy {

    /** Паттерн тега: {{html variable }} или {{html object.property }} */
    private static final Pattern HTML_PLACEHOLDER = Pattern.compile(
        "\\{\\{\\s*html\\s+([\\w.]+)\\s*\\}\\}"
    );

    @Override
    public void process(PipelineContext context) {
        log.debug("Processing html tags...");

        Map<String, Object> data = context.getData();

        if (context.getFormat() == PipelineContext.DocumentFormat.DOCX) {
            processDocxHtml(context, data);
        }
    }

    @Override
    public int getPriority() {
        return 3; // На уровне с Markdown, перед jinjava/placeholder
    }

    // ==================== DOCX ====================

    /**
     * Обработка html тегов в DOCX документе
     */
    private void processDocxHtml(PipelineContext context, Map<String, Object> data) {
        DocxDocument docxDoc = (DocxDocument) context.getDocument();
        if (docxDoc == null) {
            log.warn("DOCX document is null, skipping html processing");
            return;
        }

        // Собираем параграфы заранее, так как insertNewParagraph может менять список
        List<XWPFParagraph> paragraphs = new ArrayList<>(docxDoc.getParagraphs());
        for (XWPFParagraph paragraph : paragraphs) {
            replaceHtmlInParagraph(paragraph, data);
        }

        // Заменяем в таблицах
        for (XWPFTable table : docxDoc.getTables()) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    List<XWPFParagraph> cellParagraphs = new ArrayList<>(cell.getParagraphs());
                    for (XWPFParagraph paragraph : cellParagraphs) {
                        replaceHtmlInParagraph(paragraph, data);
                    }
                }
            }
        }

        log.debug("DOCX html processed");
    }

    /**
     * Заменяет html теги в параграфе DOCX с сохранением форматирования
     */
    private void replaceHtmlInParagraph(XWPFParagraph paragraph, Map<String, Object> data) {
        List<XWPFRun> runs = paragraph.getRuns();
        if (runs == null || runs.isEmpty()) {
            return;
        }

        // Собираем весь текст параграфа (Word может разбивать тег по разным ранам)
        StringBuilder fullText = new StringBuilder();
        for (XWPFRun run : runs) {
            String text = run.getText(0);
            fullText.append(text != null ? text : "");
        }

        String text = fullText.toString();

        // Проверяем наличие html тегов
        if (!text.contains("{{html")) {
            return;
        }

        // Заменяем все html теги на HTML-контент из переменных
        String html = processHtmlTags(text, data);

        if (html.isEmpty()) {
            clearParagraph(paragraph);
            return;
        }

        // Конвертируем HTML в XWPF элементы с форматированием
        HtmlToXwpf.appendHtmlToParagraph(paragraph, html);
    }

    // ==================== Обработка тегов ====================

    /**
     * Заменяет все {{html variable}} теги на HTML-контент (для DOCX)
     */
    private String processHtmlTags(String text, Map<String, Object> data) {
        Matcher matcher = HTML_PLACEHOLDER.matcher(text);
        StringBuffer result = new StringBuffer();

        while (matcher.find()) {
            String variable = matcher.group(1);
            String html = getStringFromContext(data, variable);
            matcher.appendReplacement(result, Matcher.quoteReplacement(html));
        }
        matcher.appendTail(result);

        return result.toString();
    }

    // ==================== Вспомогательные методы ====================

    /**
     * Получает строку (HTML) из контекста по пути (object.property -> data.get("object").get("property"))
     */
    @SuppressWarnings("unchecked")
    private static String getStringFromContext(Map<String, Object> data, String path) {
        if (data == null || path == null || path.isEmpty()) {
            return "";
        }

        Object value = data;
        String[] keys = path.split("\\.");

        for (String key : keys) {
            if (value == null) {
                return "";
            }
            if (value instanceof Map) {
                value = ((Map<String, Object>) value).get(key);
            } else {
                return "";
            }
        }

return value != null ? value.toString() : "";
    }

    /**
     * Очищает все runs в параграфе
     */
    private static void clearParagraph(XWPFParagraph paragraph) {
        for (int i = paragraph.getRuns().size() - 1; i >= 0; i--) {
            paragraph.removeRun(i);
        }
    }
}
