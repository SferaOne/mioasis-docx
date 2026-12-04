package ru.mioasis.docx.engine.pipeline;

import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.CopyOnWriteArrayList;
import lombok.Data;
import lombok.Builder;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

/**
 * Контекст выполнения pipeline обработки шаблона.
 * Передается между всеми стратегиями для обмена данными.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PipelineContext {
    
    /** Данные для подстановки в шаблон */
    private Map<String, Object> data;
    
    /** Список активных стратегий для выполнения */
    @Builder.Default
    private List<TagStrategy> strategies = new CopyOnWriteArrayList<>();
    
    /** Результат обработки - изменённый документ */
    private Object document;
    
    /** Временное хранилище для обмена данными между стратегиями */
    @Builder.Default
    private Map<String, Object> scratch = new java.util.HashMap<>();
    
    /** Блоки, извлечённые из include/import */
    @Builder.Default
    private Map<String, String> extractedBlocks = new java.util.HashMap<>();
    
    /** Пути к внешним файлам (для include/import) */
    @Builder.Default
    private List<String> templatePaths = new CopyOnWriteArrayList<>();
    
    /** Базовая директория для поиска внешних файлов */
    private String baseDir;
    
    /** Формат документа: DOCX */
    private DocumentFormat format;
    
    /** Список ошибок, возникших при обработке шаблона */
    @Builder.Default
    private List<EngineError> errors = new ArrayList<>();

    /** Язык сообщений об ошибках (en или ru) */
    @Builder.Default
    private String errorLanguage = "en";
    
    public enum DocumentFormat {
        DOCX
    }
    
    /**
     * Добавляет стратегию в pipeline
     */
    public void addStrategy(TagStrategy strategy) {
        if (!strategies.contains(strategy)) {
            strategies.add(strategy);
            strategies.sort(java.util.Comparator.comparingInt(TagStrategy::getPriority));
        }
    }
    
    /**
     * Выполняет все стратегии в порядке приоритета.
     * Каждая стратегия выполняется в try-catch: при ошибке стратегия
     * пропускается, ошибка добавляется в список, а pipeline продолжается.
     */
    public void execute() {
        strategies.sort(java.util.Comparator.comparingInt(TagStrategy::getPriority));
        ErrorMessages errorMessages = new ErrorMessages(errorLanguage);
        for (TagStrategy strategy : strategies) {
            try {
                strategy.process(this);
            } catch (Exception e) {
                String strategyName = strategy.getClass().getSimpleName();
                errors.add(new EngineError(
                    EngineError.ErrorType.OTHER,
                    errorMessages.getStrategyFailed(strategyName, e.getMessage()),
                    strategyName,
                    truncateStackTrace(e),
                    -1,
                    null
                ));
            }
        }
    }

    /**
     * Усекает stack trace до первых 5 строк для компактного отображения.
     */
    private static String truncateStackTrace(Exception e) {
        StackTraceElement[] elements = e.getStackTrace();
        if (elements == null || elements.length == 0) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(elements.length, 5);
        for (int i = 0; i < limit; i++) {
            sb.append(elements[i].toString()).append("\n");
        }
        return sb.toString();
    }
    
    /**
     * Получает значение из scratch с дефолтом
     */
    @SuppressWarnings("unchecked")
    public <T> T getScratch(String key, T defaultValue) {
        return (T) scratch.getOrDefault(key, defaultValue);
    }
    
    /**
     * Сохраняет значение в scratch
     */
    public void setScratch(String key, Object value) {
        scratch.put(key, value);
    }
}
