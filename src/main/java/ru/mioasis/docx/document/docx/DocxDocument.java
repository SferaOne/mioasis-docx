package ru.mioasis.docx.document.docx;

import java.io.*;
import java.nio.file.*;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.*;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.*;

/**
 * Обёртка над DOCX документом для обработки тегов.
 * Предоставляет доступ к параграфам, таблицам и их содержимому.
 */
@Slf4j
@Data
public class DocxDocument {
    
    private final Path templatePath;
    private XWPFDocument document;
    
    public DocxDocument(Path templatePath) throws IOException {
        this.templatePath = templatePath;
        this.document = new XWPFDocument(Files.newInputStream(templatePath));
    }
    
    /**
     * Извлекает текст из всех элементов документа для анализа тегов
     */
    public String extractAllText() {
        StringBuilder text = new StringBuilder();
        
        // Текст из параграфов
        for (XWPFParagraph paragraph : document.getParagraphs()) {
            text.append(paragraph.getText()).append("\n");
        }
        
        // Текст из таблиц
        for (XWPFTable table : document.getTables()) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    text.append(cell.getText()).append("\t");
                }
                text.append("\n");
            }
        }
        
        return text.toString();
    }
    
    /**
     * Получает все параграфы документа
     */
    public java.util.List<XWPFParagraph> getParagraphs() {
        return document.getParagraphs();
    }
    
    /**
     * Получает все таблицы документа
     */
    public java.util.List<XWPFTable> getTables() {
        return document.getTables();
    }
    
    /**
     * Устанавливает новый параграф
     */
    public void setParagraphs(java.util.List<XWPFParagraph> paragraphs) {
        // В POI нет прямого метода set, нужно работать через remove/add
        log.debug("Setting paragraphs not directly supported");
    }
    
    /**
     * Сохраняет документ в указанный путь
     */
    public void save(Path outputPath) throws IOException {
        try (FileOutputStream out = new FileOutputStream(outputPath.toFile())) {
            document.write(out);
        }
    }
    
    /**
     * Получает InputStream для чтения
     */
    public InputStream getInputStream() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        document.write(baos);
        return new ByteArrayInputStream(baos.toByteArray());
    }
    
    /**
     * Возвращает сырой XWPFDocument для прямой манипуляции
     */
    public XWPFDocument getRawDocument() {
        return document;
    }
    
    /**
     * Перезагружает документ из массива байт (ZIP).
     * Используется стратегией JinjavaStrategy для замены document.xml
     * и создания нового XWPFDocument из изменённого ZIP.
     */
    public void reloadFromBytes(byte[] docxBytes) throws IOException {
        // Сначала парсим новый документ: если XML невалиден, исключение оставит
        // старый документ открытым и пригодным для сохранения/рендера ошибок
        XWPFDocument newDocument = new XWPFDocument(new ByteArrayInputStream(docxBytes));
        if (document != null) {
            try {
                document.close();
            } catch (IOException e) {
                log.warn("Error closing old document: {}", e.getMessage());
            }
        }
        document = newDocument;
    }
    
    /**
     * Освобождает ресурсы
     */
    public void close() {
        if (document != null) {
            try {
                document.close();
            } catch (IOException e) {
                log.warn("Error closing document: {}", e.getMessage());
            }
        }
    }
}
