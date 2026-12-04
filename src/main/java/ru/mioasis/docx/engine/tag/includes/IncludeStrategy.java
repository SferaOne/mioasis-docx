package ru.mioasis.docx.engine.tag.includes;

import java.nio.file.*;

import lombok.extern.slf4j.Slf4j;
import ru.mioasis.docx.document.docx.DocxDocument;
import ru.mioasis.docx.engine.pipeline.PipelineContext;
import ru.mioasis.docx.engine.pipeline.TagStrategy;

/**
 * Стратегия обработки include/import тегов:
 * - {% include file.docx %} - включение файла целиком
 * - {% include file.md %} - включение markdown файла (конвертируется в HTML)
 * - {% from file.docx import block_name %} - импорт блока из файла
 * - {% from file.md import block_name %} - импорт markdown блока
 * 
 * Разметка блоков в файле источнике:
 * {% set block_name %} ... {% endset %}
 */
@Slf4j
public class IncludeStrategy implements TagStrategy {
    
    @Override
    public void process(PipelineContext context) {
        log.debug("Processing includes...");
        
        // Получаем базовую директорию из документа
        Object document = context.getDocument();
        if (!(document instanceof DocxDocument docxDoc)) {
            log.warn("Document is null or not a DOCX document, skipping include processing");
            return;
        }
        
        Path baseDir = docxDoc.getTemplatePath().getParent();
        if (baseDir == null) {
            baseDir = Paths.get(".");
        }
        
        // Создаём процессор с базовой директорией
        IncludeProcessor processor = new IncludeProcessor(baseDir);
        
        // Обрабатываем include теги
        processor.processDocxIncludes(docxDoc);
        processor.processDocxImports(docxDoc, context.getExtractedBlocks());
    }
    
    @Override
    public int getPriority() {
        return 2; // Include обрабатывается перед placeholder, после loops
    }
}
