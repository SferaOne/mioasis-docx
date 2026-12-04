package ru.mioasis.docx.document.docx;

import java.util.*;
import java.util.regex.*;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.*;

/**
 * Импорт класса копира ячеек. Надстройка из-за необходимости обхода
 * error: clone() has protected access in Object XWPFTableCell newCell = cell.clone();
 */

import ru.mioasis.docx.engine.utils.CellCopier;

/**
 * Processor для обработки тегов в DOCX документе.
 * Реализует фактическую замену placeholder, loops, include и markdown тегов.
 */
@Slf4j
public class DocxProcessor {
    
    private final DocxDocument document;
    private final Map<String, Object> data;
    
    // Regex паттерны
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile(
        "\\{\\{\\s*([a-zA-Z0-9а-яА-яёЁ._-]+)\\s*\\}\\}"
    );
    
    private static final Pattern TR_LOOP_START = Pattern.compile(
        "\\{%\\s*tr\\s+for\\s+(\\w+)\\s+in\\s+(\\w+(\\.\\w+)*)\\s*%\\}"
    );
    
    private static final Pattern TC_LOOP_START = Pattern.compile(
        "\\{%\\s*tc\\s+for\\s+(\\w+)\\s+in\\s+(\\w+(\\.\\w+)*)\\s*%\\}"
    );
    
    private static final Pattern LOOP_END = Pattern.compile(
        "\\{%\\s*(tr|tc)\\s+endfor\\s*%\\}"
    );
    
    public DocxProcessor(DocxDocument document, Map<String, Object> data) {
        this.document = document;
        this.data = data;
    }
    
    /**
     * Заменяет placeholder теги {{ variable }} в параграфах
     */
    public void processPlaceholders() {
        for (XWPFParagraph paragraph : document.getParagraphs()) {
            replaceInParagraph(paragraph);
        }
    }
    
    /**
     * Заменяет placeholder теги в ячейках таблиц
     */
    public void processPlaceholdersInTables() {
        for (XWPFTable table : document.getTables()) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    for (XWPFParagraph paragraph : cell.getParagraphs()) {
                        replaceInParagraph(paragraph);
                    }
                }
            }
        }
    }
    
    /**
     * Заменяет placeholder в параграфе
     */
    private void replaceInParagraph(XWPFParagraph paragraph) {
        for (XWPFRun run : paragraph.getRuns()) {
            String text = run.getText(0);
            if (text != null && text.contains("{{")) {
                String newText = replacePlaceholdersInText(text);
                if (!newText.equals(text)) {
                    run.setText(newText, 0);
                }
            }
        }
    }
    
    /**
     * Заменяет все placeholder в текстовой строке
     */
    private String replacePlaceholdersInText(String text) {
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
     * Обрабатывает loop теги {%tr for item in items %}...{%tr endfor %}
     * Дублирует строки таблицы для каждого элемента коллекции
     */
    public void processRowLoops() {
        for (XWPFTable table : document.getTables()) {
            processTableLoops(table);
        }
    }
    
    /**
     * Обрабатывает loop теги в таблице
     */
    private void processTableLoops(XWPFTable table) {
        List<XWPFTableRow> rows = table.getRows();
        
        // Ищем строки с loop start и end
        for (int i = 0; i < rows.size(); i++) {
            XWPFTableRow row = rows.get(i);
            String rowText = getTextFromRow(row);
            
            Matcher startMatcher = TR_LOOP_START.matcher(rowText);
            if (startMatcher.find()) {
                String itemName = startMatcher.group(1);
                String collectionPath = startMatcher.group(2);
                
                // Ищем endfor
                int endRow = findEndRow(rows, i);
                if (endRow > i) {
                    // Получаем коллекцию данных
                    Object collection = getValue(data, collectionPath);
                    if (collection instanceof List) {
                        List<?> items = (List<?>) collection;
                        
                        // Количество строк для дублирования (исключая start и end)
                        int loopBodyRows = endRow - i - 1;
                        
                        if (loopBodyRows > 0 && !items.isEmpty()) {
                            // Клонируем body строки для каждого элемента
                            for (int j = items.size() - 1; j >= 0; j--) {
                                Object item = items.get(j);
                                Map<String, Object> loopContext = new HashMap<>(data);
                                loopContext.put(itemName, item);
                                
                                // Клонируем строки body
                                for (int k = 0; k < loopBodyRows; k++) {
                                    XWPFTableRow newRow = table.createRow();
                                    copyRowContent(row, newRow, 1); // +1 т.к. вставляем после start
                                    
                                    // Заменяем placeholder в новой строке
                                    processRowWithContext(newRow, loopContext);
                                }
                            }
                            
                            // Удаляем original body и end строки
                            for (int j = endRow; j > i + 1; j--) {
                                table.removeRow(j);
                            }
                            
                            // Заменяем placeholder в start строке
                            processRowWithContext(row, Map.of(itemName, items.get(0)));
                        }
                        
                        // Удаляем end строку
                        table.removeRow(endRow);
                    }
                }
            }
        }
    }
    
    /**
     * Обрабатывает loop теги {%tc for item in items %}...{%tc endfor %}
     * Дублирует колонки (ячейки) для каждого элемента коллекции
     */
    public void processColumnLoops() {
        for (XWPFTable table : document.getTables()) {
            processColumnLoopsInTable(table);
        }
    }
    
    /**
     * Обрабатывает loop по колонкам в таблице
     */
    private void processColumnLoopsInTable(XWPFTable table) {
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
                
                // Ищем endfor в следующих ячейках
                int endCell = findEndCell(cell, cells, i + 1);
                if (endCell > i) {
                    Object collection = getValue(data, collectionPath);
                    if (collection instanceof List) {
                        List<?> items = (List<?>) collection;
                        
                        if (!items.isEmpty()) {
                            // Клонируем ячейки для каждого элемента
                            for (int j = items.size() - 1; j >= 0; j--) {
//                                XWPFTableCell newCell = cell.clone();
                                XWPFTableCell newCell = CellCopier.clone(cell, firstRow);
                                // Вставляем перед end ячейкой
                                int insertIndex = endCell;
                                cells.add(insertIndex, newCell);
                                
                                // Обновляем текст в строках
                                for (XWPFTableRow row : rows) {
                                    List<XWPFTableCell> rowCells = row.getTableCells();
                                    if (insertIndex < rowCells.size()) {
                                        XWPFTableCell sourceCell = rowCells.get(
                                            Math.min(i, rowCells.size() - 1)
                                        );
                                        XWPFTableCell targetCell = rowCells.get(insertIndex);
                                        copyCellContent(sourceCell, targetCell);
                                    }
                                }
                            }
                            
                            // Удаляем end ячейку и обновляем счётчики
                            cells.remove(endCell);
                        }
                    }
                }
            }
        }
    }
    
    /**
     * Находит строку с endfor после startRow
     */
    private int findEndRow(List<XWPFTableRow> rows, int startRow) {
        for (int i = startRow + 1; i < rows.size(); i++) {
            String rowText = getTextFromRow(rows.get(i));
            if (LOOP_END.matcher(rowText).find()) {
                return i;
            }
        }
        return -1;
    }
    
    /**
     * Находит ячейку с endfor после startCell
     */
    private int findEndCell(XWPFTableCell startCell, List<XWPFTableCell> cells, int startIndex) {
        for (int i = startIndex; i < cells.size(); i++) {
            String cellText = cells.get(i).getText();
            if (LOOP_END.matcher(cellText).find()) {
                return i;
            }
        }
        return -1;
    }
    
    /**
     * Обрабатывает строку с контекстом loop
     */
    private void processRowWithContext(XWPFTableRow row, Map<String, Object> context) {
        for (XWPFTableCell cell : row.getTableCells()) {
            for (XWPFParagraph paragraph : cell.getParagraphs()) {
                for (XWPFRun run : paragraph.getRuns()) {
                    String text = run.getText(0);
                    if (text != null && text.contains("{{")) {
                        String newText = replacePlaceholdersInTextWithContext(text, context);
                        run.setText(newText, 0);
                    }
                }
            }
        }
    }
    
    /**
     * Заменяет placeholder с учётом loop контекста
     */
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
    
    /**
     * Копирует содержимое строки в другую строку
     */
    private void copyRowContent(XWPFTableRow source, XWPFTableRow target, int offset) {
        List<XWPFTableCell> sourceCells = source.getTableCells();
        for (int i = 0; i < sourceCells.size(); i++) {
            XWPFTableCell sourceCell = sourceCells.get(i);
            XWPFTableCell targetCell = target.getCell(i);
            if (targetCell == null) {
                targetCell = target.addNewTableCell();
            }
            copyCellContent(sourceCell, targetCell);
        }
    }
    
    /**
     * Копирует содержимое ячейки
     */
    private void copyCellContent(XWPFTableCell source, XWPFTableCell target) {
        // Очищаем целевую ячейку
        target.removeParagraph(0);
        
        // Копируем параграфы
        for (XWPFParagraph srcParagraph : source.getParagraphs()) {
            XWPFParagraph targetParagraph = target.addParagraph();
            copyParagraph(srcParagraph, targetParagraph);
        }
    }
    
    /**
     * Копирует параграф
     */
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
     * Получает текст из строки таблицы
     */
    private String getTextFromRow(XWPFTableRow row) {
        StringBuilder text = new StringBuilder();
        for (XWPFTableCell cell : row.getTableCells()) {
            text.append(cell.getText()).append(" ");
        }
        return text.toString();
    }
    
    /**
     * Получает значение из контекста по пути (user.name)
     */
    @SuppressWarnings("unchecked")
    private Object getValue(Map<String, Object> data, String path) {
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
