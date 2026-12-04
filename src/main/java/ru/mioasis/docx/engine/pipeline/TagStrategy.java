package ru.mioasis.docx.engine.pipeline;

/**
 * Интерфейс стратегии обработки тегов в шаблоне.
 * Каждая стратегия отвечает за свой тип тегов (placeholder, loop, include, markdown).
 */
public interface TagStrategy {
    
    /**
     * Выполняет обработку тегов текущего типа в документе.
     * 
     * @param context контекст обработки с данными и состоянием
     */
    void process(PipelineContext context);
    
    /**
     * Возвращает приоритет выполнения стратегии.
     * Меньший приоритет выполняется раньше.
     */
    default int getPriority() {
        return Integer.MAX_VALUE;
    }
}
