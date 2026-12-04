package ru.mioasis.docx.engine.pipeline;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Представляет ошибку, возникшую при обработке шаблона.
 * Ошибки сохраняются и выводятся в виде комментариев в итоговый документ.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EngineError {

    /** Тип ошибки */
    private ErrorType type;

    /** Сообщение об ошибке */
    private String message;

    /** Имя переменной или тега, вызвавшего ошибку (если применимо) */
    private String source;

    /** Стек трассировки (если применимо) */
    private String stackTrace;

    /** Индекс параграфа в документе (-1 если неизвестен) */
    private int paragraphIndex = -1;

    /** Текст параграфа, в котором произошла ошибка */
    private String paragraphText;

    public EngineError(ErrorType type, String message, String source, String stackTrace) {
        this.type = type;
        this.message = message;
        this.source = source;
        this.stackTrace = stackTrace;
        this.paragraphIndex = -1;
        this.paragraphText = null;
    }

    public enum ErrorType {
        RENDERING,    // Ошибка рендеринга Jinjava
        MODIFIER,     // Ошибка модификатора
        INCLUDE,      // Ошибка include/import
        MARKDOWN,     // Ошибка парсинга markdown
        HTML,         // Ошибка парсинга HTML
        IMAGE,        // Ошибка обработки изображения
        OTHER         // Прочая ошибка
    }
}
