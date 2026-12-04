package ru.mioasis.docx.engine.tag.modifier;

import java.util.Locale;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * Модификатор {%fn upper(value) %}.
 * Преобразует строку в верхний регистр.
 * 
 * Примеры:
 *   {%fn upper({{userName}}) %}
 */
@Slf4j
public class UpperModifier extends AbstractModifier implements Modifier {
    
    @Override
    public String getName() {
        return "upper";
    }
    
    @Override
    public String apply(String arg, Map<String, Object> data) {
        String value = arg.trim();
        log.debug("UpperModifier: arg='{}', value='{}'", arg, value);
        if (value.isEmpty()) {
            log.debug("UpperModifier: value is empty, returning ''");
            return "";
        }
        String result = value.toUpperCase(Locale.ROOT);
        log.debug("UpperModifier: uppercased to '{}'", result);
        return result;
    }
}
