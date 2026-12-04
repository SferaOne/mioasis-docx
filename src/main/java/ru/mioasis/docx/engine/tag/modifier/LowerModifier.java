package ru.mioasis.docx.engine.tag.modifier;

import java.util.Locale;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * Модификатор {%fn lower(value) %}.
 * Преобразует строку в нижний регистр.
 * 
 * Примеры:
 *   {%fn lower({{userName}}) %}
 */
@Slf4j
public class LowerModifier extends AbstractModifier implements Modifier {
    
    @Override
    public String getName() {
        return "lower";
    }
    
    @Override
    public String apply(String arg, Map<String, Object> data) {
        String value = arg.trim();
        log.debug("LowerModifier: arg='{}', value='{}'", arg, value);
        if (value.isEmpty()) {
            log.debug("LowerModifier: value is empty, returning ''");
            return "";
        }
        String result = value.toLowerCase(Locale.ROOT);
        log.debug("LowerModifier: lowercased to '{}'", result);
        return result;
    }
}
