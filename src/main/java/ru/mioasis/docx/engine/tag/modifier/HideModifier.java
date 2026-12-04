package ru.mioasis.docx.engine.tag.modifier;

import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * Модификатор {%fn hide(value) %}.
 * Если значение пустое, возвращает пустую строку.
 * 
 * Примеры:
 *   {%fn hide({{userName}}) %}
 *   {%fn hide({{address}}) %}
 */
@Slf4j
public class HideModifier extends AbstractModifier implements Modifier {
    
    @Override
    public String getName() {
        return "hide";
    }
    
    @Override
    public String apply(String arg, Map<String, Object> data) {
        String value = arg.trim();
        log.debug("HideModifier: arg='{}', value='{}'", arg, value);
        if (value.isEmpty()) {
            log.debug("HideModifier: value is empty, returning ''");
            return "";
        }
        log.debug("HideModifier: returning '{}'", value);
        return value;
    }
}
