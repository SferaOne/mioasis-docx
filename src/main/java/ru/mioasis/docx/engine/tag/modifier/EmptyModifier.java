package ru.mioasis.docx.engine.tag.modifier;

import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * Модификатор {%fn empty(value) %}.
 * Если значение пустое, возвращает "Не указан".
 * 
 * Примеры:
 *   {%fn empty({{userName}}) %}   — если userName пустое, вернёт "Не указан"
 *   {%fn empty("hello") %}        — вернёт "hello"
 */
@Slf4j
public class EmptyModifier extends AbstractModifier implements Modifier {
    
    @Override
    public String getName() {
        return "empty";
    }
    
    @Override
    public String apply(String arg, Map<String, Object> data) {
        String value = extractValue(arg);
        log.debug("EmptyModifier: arg='{}', value='{}'", arg, value);
        if (value == null || value.trim().isEmpty()) {
            log.debug("EmptyModifier: value is empty, returning 'Не указан'");
            return "Не указан";
        }
        log.debug("EmptyModifier: returning '{}'", value);
        return value;
    }
    
    private String extractValue(String arg) {
        if (arg == null) return "";
        String trimmed = arg.trim();
        if ((trimmed.startsWith("\"") && trimmed.endsWith("\"")) ||
            (trimmed.startsWith("'") && trimmed.endsWith("'"))) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }
}
