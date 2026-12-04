package ru.mioasis.docx.engine.tag.loops;

import java.util.*;
import java.util.regex.*;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.*;
import ru.mioasis.docx.document.docx.DocxDocument;
import ru.mioasis.docx.engine.pipeline.PipelineContext;
import ru.mioasis.docx.engine.pipeline.TagStrategy;
import ru.mioasis.docx.engine.utils.CellCopier;

/**
 * Стратегия обработки loop тегов:
 * - {%tr for item in items %} - цикл по строкам таблицы
 * - {%tc for item in items %} - цикл по колонкам таблицы
 * - {%tr endfor %}, {%tc endfor %} - конец цикла
 */
@Slf4j
public class LoopStrategy implements TagStrategy {
    
    // Шаблоны для обнаружения тегов
    private static final Pattern TR_LOOP_START = Pattern.compile(
        "\\{%\\s*tr\\s+for\\s+(\\w+)\\s+in\\s+(\\w+(\\.\\w+)*)\\s*%\\}",
        Pattern.MULTILINE
    );
    
    private static final Pattern TC_LOOP_START = Pattern.compile(
        "\\{%\\s*tc\\s+for\\s+(\\w+)\\s+in\\s+(\\w+(\\.\\w+)*)\\s*%\\}",
        Pattern.MULTILINE
    );
    
    private static final Pattern LOOP_END = Pattern.compile(
        "\\{%\\s*(tr|tc)\\s+endfor\\s*%\\}",
        Pattern.MULTILINE
    );
    
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile(
        "\\{\\{\\s*([a-zA-Z0-9а-яА-яёЁ._-]+)\\s*\\}\\}"
    );
    
    @Override
    public void process(PipelineContext context) {
        log.debug("Processing loops...");
        
        if (context.getFormat() == PipelineContext.DocumentFormat.DOCX) {
            processDocxLoops(context);
        }
    }
    
    @Override
    public int getPriority() {
        return 4; // Loops обрабатываются перед placeholder
    }
    
    /**
     * Обработка loop тегов в DOCX документе
     */
    private void processDocxLoops(PipelineContext context) {
        DocxDocument docxDoc = (DocxDocument) context.getDocument();
        if (docxDoc == null) {
            log.warn("DOCX document is null, skipping loop processing");
            return;
        }
        
        Map<String, Object> data = context.getData();
        
        // Обрабатываем строковые циклы
        for (XWPFTable table : docxDoc.getTables()) {
            processRowLoops(table, data);
        }
        
        // Обрабатываем колонковые циклы
        for (XWPFTable table : docxDoc.getTables()) {
            processColumnLoops(table, data);
        }
        
        log.debug("DOCX loops processed");
    }
    
    // ==================== DOCX ====================
    
    /**
     * Обрабатывает loop теги {%tr for item in items %}...{%tr endfor %} в таблице.
     * 
     * Поддерживает два варианта размещения:
     * 1. Многострочный: start тег в одной строке, body в следующей(их), end в последней
     *    Row0: {%tr for item in items %}
     *    Row1: {{item.name}} - {{item.value}}
     *    Row2: {%tr endfor %}
     * 
     * 2. Однострочный: все теги в одной строке
     *    Row0: {%tr for item in items %} {{item.name}} - {{item.value}} {%tr endfor %}
     */
    private void processRowLoops(XWPFTable table, Map<String, Object> data) {
        List<XWPFTableRow> rows = table.getRows();
        
        for (int i = 0; i < rows.size(); i++) {
            XWPFTableRow row = rows.get(i);
            String rowText = getTextFromRow(row);
            
            Matcher startMatcher = TR_LOOP_START.matcher(rowText);
            if (!startMatcher.find()) {
                continue;
            }
            
            String itemName = startMatcher.group(1);
            String collectionPath = startMatcher.group(2);
            
            // Ищем end тег — сначала в этой же строке, потом в последующих
            boolean inlineLoop = LOOP_END.matcher(rowText).find();
            int endRow = inlineLoop ? i : findEndRow(rows, i);
            
            if (!inlineLoop && endRow < 0) {
                continue;
            }
            
            Object collection = getValue(data, collectionPath);
            if (!(collection instanceof List)) {
                continue;
            }
            
            List<?> items = (List<?>) collection;
            
            if (inlineLoop) {
                // Однострочный loop: все теги в одной строке
                processInlineRowLoop(table, i, itemName, items, data);
            } else {
                // Многострочный loop: start, body, end в разных строках
                processMultiRowLoop(table, i, endRow, itemName, items, data);
            }
            
            // Обновляем список строк, т.к. индексы изменились
            rows = table.getRows();
            i = -1; // Начинаем заново
        }
    }
    
    /**
     * Обрабатывает однострочный loop: start и end теги в одной строке.
     * Извлекает body (текст между start и end тегами), для каждого элемента
     * создаёт новую строку с заменёнными placeholders.
     */
    private void processInlineRowLoop(XWPFTable table, int rowIndex,
            String itemName, List<?> items, Map<String, Object> data) {
        XWPFTableRow row = table.getRow(rowIndex);
        if (row == null) return;
        
        // Извлекаем body из каждой ячейки: убираем {%tr for ... %} и {%tr endfor %}
        // Оставляем только {{item.xxx}} placeholders
        List<String> cellTemplates = new ArrayList<>();
        for (XWPFTableCell cell : row.getTableCells()) {
            String cellText = cell.getText();
            // Убираем start тег
            cellText = TR_LOOP_START.matcher(cellText).replaceAll("");
            // Убираем end тег
            cellText = LOOP_END.matcher(cellText).replaceAll("");
            cellTemplates.add(cellText.trim());
        }
        
        if (items.isEmpty()) {
            // Нет элементов — очищаем строку
            for (XWPFTableCell cell : row.getTableCells()) {
                clearCell(cell);
            }
            return;
        }
        
        // Первый элемент: обрабатываем в текущей строке
        Map<String, Object> firstContext = new HashMap<>(data);
        firstContext.put(itemName, items.get(0));
        applyCellTemplates(row, cellTemplates, firstContext);
        
        // Остальные элементы: создаём новые строки после текущей
        for (int j = 1; j < items.size(); j++) {
            Map<String, Object> itemContext = new HashMap<>(data);
            itemContext.put(itemName, items.get(j));
            
            // Создаём новую строку после текущей
            int insertPos = rowIndex + j;
            XWPFTableRow newRow = insertTableRow(table, insertPos);
            // Копируем структуру ячеек из исходной строки
            copyRowStructure(row, newRow);
            applyCellTemplates(newRow, cellTemplates, itemContext);
        }
    }
    
    /**
     * Обрабатывает многострочный loop: start в row[i], body в row[i+1..endRow-1], end в row[endRow].
     */
    private void processMultiRowLoop(XWPFTable table, int startRow, int endRow,
            String itemName, List<?> items, Map<String, Object> data) {
        List<XWPFTableRow> rows = table.getRows();
        int bodyStart = startRow + 1;
        int bodyEnd = endRow - 1;
        int loopBodyRows = bodyEnd - bodyStart + 1;
        
        if (loopBodyRows <= 0 || items.isEmpty()) {
            // Нет body или нет элементов — удаляем start и end строки
            table.removeRow(endRow);
            table.removeRow(startRow);
            return;
        }
        
        // Сохраняем шаблоны body-строк (копируем содержимое ячеек)
        List<List<String>> bodyTemplates = new ArrayList<>();
        for (int b = bodyStart; b <= bodyEnd; b++) {
            List<String> cellTexts = new ArrayList<>();
            for (XWPFTableCell cell : rows.get(b).getTableCells()) {
                cellTexts.add(cell.getText());
            }
            bodyTemplates.add(cellTexts);
        }
        
        // Первый элемент: обрабатываем body-строки на месте
        Map<String, Object> firstContext = new HashMap<>(data);
        firstContext.put(itemName, items.get(0));
        for (int b = bodyStart; b <= bodyEnd; b++) {
            applyCellTemplates(rows.get(b), bodyTemplates.get(b - bodyStart), firstContext);
        }
        
        // Остальные элементы: вставляем новые строки после body
        for (int j = 1; j < items.size(); j++) {
            Map<String, Object> itemContext = new HashMap<>(data);
            itemContext.put(itemName, items.get(j));
            
            for (int k = 0; k < loopBodyRows; k++) {
                int insertPos = bodyEnd + (j - 1) * loopBodyRows + k + 1;
                XWPFTableRow newRow = insertTableRow(table, insertPos);
                // Копируем структуру из body-строки
                copyRowStructure(rows.get(bodyStart + k), newRow);
                applyCellTemplates(newRow, bodyTemplates.get(k), itemContext);
            }
        }
        
        // Удаляем end тег строку (endRow + смещение от вставленных строк)
        int endRowToDelete = endRow + (items.size() - 1) * loopBodyRows;
        table.removeRow(endRowToDelete);
        
        // Удаляем start тег строку
        table.removeRow(startRow);
    }
    
    /**
     * Вставляет новую строку в таблицу на указанную позицию.
     */
    private XWPFTableRow insertTableRow(XWPFTable table, int pos) {
        try {
            org.openxmlformats.schemas.wordprocessingml.x2006.main.CTRow ctRow =
                table.getCTTbl().insertNewTr(pos);
            return new XWPFTableRow(ctRow, table);
        } catch (Exception e) {
            log.warn("Failed to insert row at position {}, falling back to createRow", pos);
            return table.createRow();
        }
    }
    
    /**
     * Копирует структуру ячеек из source в target (создаёт ячейки с теми же свойствами).
     */
    private void copyRowStructure(XWPFTableRow source, XWPFTableRow target) {
        for (int i = 0; i < source.getTableCells().size(); i++) {
            XWPFTableCell targetCell = target.getCell(i);
            if (targetCell == null) {
                targetCell = target.addNewTableCell();
            }
            // Добавляем пустой параграф
            targetCell.addParagraph();
        }
    }
    
    /**
     * Применяет текстовые шаблоны к ячейкам строки с заменой placeholders.
     */
    private void applyCellTemplates(XWPFTableRow row, List<String> templates, Map<String, Object> context) {
        List<XWPFTableCell> cells = row.getTableCells();
        for (int i = 0; i < cells.size() && i < templates.size(); i++) {
            XWPFTableCell cell = cells.get(i);
            String template = templates.get(i);
            
            // Заменяем placeholders
            String result = replacePlaceholdersInTextWithContext(template, context);
            
            // Очищаем ячейку и записываем результат
            clearCell(cell);
            XWPFParagraph para = cell.getParagraphs().isEmpty() ? cell.addParagraph() : cell.getParagraphs().get(0);
            XWPFRun run = para.createRun();
            run.setText(result);
        }
    }
    
    /**
     * Очищает все параграфы в ячейке, оставляя один пустой.
     */
    private void clearCell(XWPFTableCell cell) {
        // Удаляем все параграфы кроме первого
        while (cell.getParagraphs().size() > 1) {
            cell.removeParagraph(0);
        }
        // Очищаем первый параграф
        if (!cell.getParagraphs().isEmpty()) {
            XWPFParagraph para = cell.getParagraphs().get(0);
            for (int i = para.getRuns().size() - 1; i >= 0; i--) {
                para.removeRun(i);
            }
        }
    }
    
    /**
     * Обрабатывает loop теги {%tc for item in items %}...{%tc endfor %} в таблице
     */
    private void processColumnLoops(XWPFTable table, Map<String, Object> data) {
        List<XWPFTableRow> rows = table.getRows();
        if (rows.isEmpty()) return;
        
        XWPFTableRow firstRow = rows.get(0);
        List<XWPFTableCell> cells = firstRow.getTableCells();
        
        for (int i = 0; i < cells.size(); i++) {
            XWPFTableCell cell = cells.get(i);
            String cellText = cell.getText();
            
            Matcher startMatcher = TC_LOOP_START.matcher(cellText);
            if (startMatcher.find()) {
                String itemName = startMatcher.group(1);
                String collectionPath = startMatcher.group(2);
                
                int endCell = findEndCell(cell, cells, i + 1);
                if (endCell > i) {
                    Object collection = getValue(data, collectionPath);
                    if (collection instanceof List) {
                        List<?> items = (List<?>) collection;
                        
                        if (!items.isEmpty()) {
                            for (int j = items.size() - 1; j >= 0; j--) {
                                XWPFTableCell newCell = CellCopier.clone(cell, firstRow);
                                cells.add(endCell, newCell);
                                
                                for (XWPFTableRow row : rows) {
                                    List<XWPFTableCell> rowCells = row.getTableCells();
                                    if (endCell < rowCells.size()) {
                                        XWPFTableCell sourceCell = rowCells.get(
                                            Math.min(i, rowCells.size() - 1)
                                        );
                                        XWPFTableCell targetCell = rowCells.get(endCell);
                                        copyCellContent(sourceCell, targetCell);
                                    }
                                }
                            }
                            
                            cells.remove(endCell);
                        }
                    }
                }
            }
        }
    }
    
    // ==================== Вспомогательные методы ====================
    
    private int findEndRow(List<XWPFTableRow> rows, int startRow) {
        for (int i = startRow + 1; i < rows.size(); i++) {
            String rowText = getTextFromRow(rows.get(i));
            if (LOOP_END.matcher(rowText).find()) {
                return i;
            }
        }
        return -1;
    }
    
    private int findEndCell(XWPFTableCell startCell, List<XWPFTableCell> cells, int startIndex) {
        for (int i = startIndex; i < cells.size(); i++) {
            String cellText = cells.get(i).getText();
            if (LOOP_END.matcher(cellText).find()) {
                return i;
            }
        }
        return -1;
    }
    
    private String getTextFromRow(XWPFTableRow row) {
        StringBuilder text = new StringBuilder();
        for (XWPFTableCell cell : row.getTableCells()) {
            text.append(cell.getText()).append(" ");
        }
        return text.toString();
    }
    
    /**
     * Заменяет placeholders в строке таблицы DOCX с заданным контекстом.
     * Word может разбивать тег {{ item.name }} по разным ранам, поэтому
     * агрегируем текст параграфа, заменяем, записываем в первый ран.
     */
    private void processRowWithContext(XWPFTableRow row, Map<String, Object> context) {
        for (XWPFTableCell cell : row.getTableCells()) {
            for (XWPFParagraph paragraph : cell.getParagraphs()) {
                List<XWPFRun> runs = paragraph.getRuns();
                if (runs == null || runs.isEmpty()) continue;
                
                // Агрегируем текст всех ранов
                StringBuilder fullText = new StringBuilder();
                for (XWPFRun run : runs) {
                    String text = run.getText(0);
                    fullText.append(text != null ? text : "");
                }
                
                String text = fullText.toString();
                if (!text.contains("{{")) continue;
                
                // Заменяем placeholders
                String newText = replacePlaceholdersInTextWithContext(text, context);
                
                // Записываем результат в первый ран, очищаем остальные
                runs.get(0).setText(newText, 0);
                for (int i = 1; i < runs.size(); i++) {
                    runs.get(i).setText("", 0);
                }
            }
        }
    }
    
    private String replacePlaceholdersInTextWithContext(String text, Map<String, Object> context) {
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(text);
        StringBuffer result = new StringBuffer();
        
        while (matcher.find()) {
            String variable = matcher.group(1);
            Object value = getValue(context, variable);
            String replacement = value != null ? value.toString() : "";
            matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(result);
        
        return result.toString();
    }
    
    private void copyCellContent(XWPFTableCell source, XWPFTableCell target) {
        target.removeParagraph(0);
        for (XWPFParagraph srcParagraph : source.getParagraphs()) {
            XWPFParagraph targetParagraph = target.addParagraph();
            copyParagraph(srcParagraph, targetParagraph);
        }
    }
    
    private void copyParagraph(XWPFParagraph source, XWPFParagraph target) {
        for (XWPFRun srcRun : source.getRuns()) {
            XWPFRun targetRun = target.createRun();
            targetRun.setText(srcRun.getText(0));
            targetRun.setBold(srcRun.isBold());
            targetRun.setItalic(srcRun.isItalic());
            targetRun.setFontSize(srcRun.getFontSize());
            targetRun.setFontFamily(srcRun.getFontFamily());
        }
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
    
    /**
     * Парсит информацию о loop из тега
     */
    public static LoopInfo parseLoopTag(String tagContent) {
        Matcher trMatcher = TR_LOOP_START.matcher(tagContent);
        if (trMatcher.find()) {
            return new LoopInfo(LoopType.ROW, trMatcher.group(1), trMatcher.group(2));
        }
        
        Matcher tcMatcher = TC_LOOP_START.matcher(tagContent);
        if (tcMatcher.find()) {
            return new LoopInfo(LoopType.COLUMN, tcMatcher.group(1), tcMatcher.group(2));
        }
        
        return null;
    }
    
    public enum LoopType {
        ROW,    // {%tr for ... %}
        COLUMN  // {%tc for ... %}
    }
    
    public record LoopInfo(LoopType type, String itemName, String collectionPath) {}
}
