package ru.mioasis.docx.engine.tag.markdown;

import java.util.*;
import java.util.regex.*;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.*;
import org.commonmark.ext.gfm.tables.TablesExtension;
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension;
import org.commonmark.ext.autolink.AutolinkExtension;
import org.commonmark.node.Node;
import org.commonmark.parser.Parser;
import org.commonmark.renderer.html.HtmlRenderer;
import ru.mioasis.docx.document.docx.DocxDocument;
import ru.mioasis.docx.engine.pipeline.PipelineContext;
import ru.mioasis.docx.engine.pipeline.TagStrategy;
import ru.mioasis.docx.engine.utils.HtmlToXwpf;

/**
 * Стратегия обработки markdown тегов:
 * - {{md variable }} - вставка markdown текста из переменной с сохранением форматирования
 */
@Slf4j
public class MarkdownStrategy implements TagStrategy {
    
    private final Parser markdownParser;
    private final HtmlRenderer htmlRenderer;
    
    private static final Pattern MD_PLACEHOLDER = Pattern.compile(
        "\\{\\{\\s*md\\s+([\\w.]+)\\s*\\}\\}"
    );
    
    public MarkdownStrategy() {
        this.markdownParser = Parser.builder()
            .extensions(List.of(
                TablesExtension.create(),
                StrikethroughExtension.create(),
                AutolinkExtension.create()
            ))
            .build();
        this.htmlRenderer = HtmlRenderer.builder()
            .extensions(List.of(
                TablesExtension.create(),
                StrikethroughExtension.create(),
                AutolinkExtension.create()
            ))
            .build();
    }
    
    @Override
    public void process(PipelineContext context) {
        log.debug("Processing markdown...");
        
        Map<String, Object> data = context.getData();
        
        if (context.getFormat() == PipelineContext.DocumentFormat.DOCX) {
            processDocxMarkdown(context, data);
        }
    }
    
    @Override
    public int getPriority() {
        return 3; // Markdown обрабатывается перед placeholder
    }
    
    /**
     * Обработка markdown тегов в DOCX документе
     */
    private void processDocxMarkdown(PipelineContext context, Map<String, Object> data) {
        DocxDocument docxDoc = (DocxDocument) context.getDocument();
        if (docxDoc == null) {
            log.warn("DOCX document is null, skipping markdown processing");
            return;
        }
        
        // Собираем параграфы заранее, так как insertNewParagraph может менять список
        List<XWPFParagraph> paragraphs = new ArrayList<>(docxDoc.getParagraphs());
        for (XWPFParagraph paragraph : paragraphs) {
            replaceMarkdownInParagraph(paragraph, data);
        }
        
        // Заменяем в таблицах
        for (XWPFTable table : docxDoc.getTables()) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    List<XWPFParagraph> cellParagraphs = new ArrayList<>(cell.getParagraphs());
                    for (XWPFParagraph paragraph : cellParagraphs) {
                        replaceMarkdownInParagraph(paragraph, data);
                    }
                }
            }
        }
        
        log.debug("DOCX markdown processed");
    }
    
    /**
     * Заменяет markdown теги в параграфе DOCX с сохранением форматирования
     */
    private void replaceMarkdownInParagraph(XWPFParagraph paragraph, Map<String, Object> data) {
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
        
        // Проверяем наличие markdown тегов
        if (!text.contains("{{md")) {
            return;
        }
        
        // Заменяем все markdown теги на HTML (с сохранением форматирования)
        String html = processMarkdownTagsToHtml(text, data);
        
        if (html.isEmpty()) {
            clearParagraph(paragraph);
            return;
        }
        
        // Конвертируем HTML в XWPF элементы с форматированием
        HtmlToXwpf.appendHtmlToParagraph(paragraph, html);
    }
    
    /**
     * Заменяет все markdown теги в тексте на HTML (для DOCX)
     */
    private String processMarkdownTagsToHtml(String text, Map<String, Object> data) {
        Matcher matcher = MD_PLACEHOLDER.matcher(text);
        StringBuffer result = new StringBuffer();
        
        while (matcher.find()) {
            String variable = matcher.group(1);
            String markdown = getMarkdownFromContext(data, variable);
            String html = markdownToHtml(markdown);
            matcher.appendReplacement(result, Matcher.quoteReplacement(html));
        }
        matcher.appendTail(result);
        
        return result.toString();
    }
    
    /**
     * Преобразует markdown текст в HTML
     */
    public String markdownToHtml(String markdown) {
        if (markdown == null || markdown.trim().isEmpty()) {
            return "";
        }
        
        // Нормализуем markdown: обеспечиваем, чтобы заголовок таблицы
        // находился на отдельной строке (иначе CommonMark не распознаёт таблицу)
        markdown = normalizeTableMarkdown(markdown);
        
        Node document = markdownParser.parse(markdown);
        return htmlRenderer.render(document);
    }
    
    /**
     * Нормализует markdown для корректного распознавания GFM-таблиц.
     *
     * CommonMark с TablesExtension требует:
     * 1. Строка-заголовок таблицы должна содержать только ячейки, разделённые '|'.
     *    Если перед первым '|' находится текст, парсер не распознаёт таблицу.
     * 2. Перед таблицей обязательно должна быть пустая строка (или начало документа).
     *
     * Метод находит строки, за которыми следует строка-разделитель таблицы
     * (| --- | --- | или | :--- | ---: | :---: |), и:
     * - Отделяет текст перед первым '|' на отдельную строку.
     * - Гарантирует наличие пустой строки перед заголовком таблицы.
     */
    private String normalizeTableMarkdown(String markdown) {
        String[] lines = markdown.split("\n", -1);
        StringBuilder result = new StringBuilder();

        // Паттерн строки-разделителя GFM-таблицы: | --- | --- |, | :--- | ---: | :---: |
        Pattern separatorPattern = Pattern.compile(
            "\\|?\\s*[-:]+\\s*(\\|\\s*[-:]+\\s*)+\\|?"
        );

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];

            // Проверяем, является ли следующая строка разделителем таблицы
            if (i + 1 < lines.length && separatorPattern.matcher(lines[i + 1].trim()).matches()) {
                int firstPipe = line.indexOf('|');
                if (firstPipe > 0) {
                    // Текст перед первым '|' — отделяем на отдельную строку
                    String beforePipe = line.substring(0, firstPipe).trim();
                    String tableHeader = line.substring(firstPipe);
                    if (!beforePipe.isEmpty()) {
                        // Гарантируем пустую строку перед таблицей
                        ensureBlankLineBefore(result);
                        result.append(beforePipe).append("\n");
                    }
                    // Пустая строка перед заголовком таблицы
                    ensureBlankLineBefore(result);
                    result.append(tableHeader).append("\n");
                    continue;
                } else {
                    // Заголовок таблицы уже на отдельной строке —
                    // гарантируем пустую строку перед ним
                    ensureBlankLineBefore(result);
                    result.append(line).append("\n");
                    continue;
                }
            }

            result.append(line).append("\n");
        }

        return result.toString().trim();
    }

    /**
     * Гарантирует наличие пустой строки в конце StringBuilder.
     * Если последняя строка не пустая, добавляет перевод строки.
     */
    private void ensureBlankLineBefore(StringBuilder sb) {
        if (sb.length() == 0) {
            return; // Начало документа — пустая строка не нужна
        }
        String content = sb.toString();
        if (!content.endsWith("\n\n")) {
            if (content.endsWith("\n")) {
                sb.append("\n");
            } else {
                sb.append("\n\n");
            }
        }
    }
    
/**
     * Получает markdown текст из контекста по пути
     */
    @SuppressWarnings("unchecked")
    public static String getMarkdownFromContext(Map<String, Object> data, String path) {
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
    
    private static void clearParagraph(XWPFParagraph paragraph) {
        for (int i = paragraph.getRuns().size() - 1; i >= 0; i--) {
            paragraph.removeRun(i);
        }
    }
}
