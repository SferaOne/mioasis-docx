package ru.mioasis.docx.document;

import java.io.*;
import java.nio.file.*;

/**
 * Базовый интерфейс для работы с документами.
 * Определяет общий контракт для DOCX документов.
 */
public interface Document {
    
    /**
     * Сохраняет документ в указанный путь
     */
    void save(Path outputPath) throws IOException;
    
    /**
     * Возвращает InputStream для чтения содержимого
     */
    InputStream getInputStream() throws IOException;
    
    /**
     * Возвращает формат документа
     */
    String getFormat();
}
