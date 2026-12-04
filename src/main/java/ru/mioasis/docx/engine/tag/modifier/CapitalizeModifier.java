package ru.mioasis.docx.engine.tag.modifier;

import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * Модификатор {%fn capitalize(value) %}.
 * Делает первую букву каждого слова заглавной, остальные буквы — строчными.
 * 
 * Примеры:
 *   {%fn capitalize({{userName}}) %}
 *   "joHn dOe" → "John Doe"
 */
@Slf4j
public class CapitalizeModifier extends AbstractModifier implements Modifier {
    
    @Override
    public String getName() {
        return "capitalize";
    }
    
    @Override
    public String apply(String arg, Map<String, Object> data) {
        String value = arg.trim();
        log.debug("CapitalizeModifier: arg='{}', value='{}'", arg, value);
        if (value.isEmpty()) {
            log.debug("CapitalizeModifier: value is empty, returning ''");
            return "";
        }
        
        // Делаем первую букву каждого слова заглавной, остальные — строчными
        StringBuilder result = new StringBuilder();
        boolean nextIsStart = true;
        for (char c : value.toCharArray()) {
            if (Character.isWhitespace(c)) {
                result.append(c);
                nextIsStart = true;
            } else if (nextIsStart) {
                result.append(Character.toUpperCase(c));
                nextIsStart = false;
            } else {
                result.append(Character.toLowerCase(c));
            }
        }
        String res = result.toString();
        log.debug("CapitalizeModifier: capitalized to '{}'", res);
        return res;
    }
}
