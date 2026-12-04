package ru.mioasis.docx.engine.tag.modifier;

import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * Модификатор {%fn coalesce(value, default) %}.
 * Если значение пустое, возвращает default.
 * 
 * Примеры:
 *   {%fn coalesce({{userName}}, "Гость") %}
 *   {%fn coalesce({{name}}, "") %}
 */
@Slf4j
public class CoalesceModifier extends AbstractModifier implements Modifier {
    
    @Override
    public String getName() {
        return "coalesce";
    }
    
    @Override
    public String apply(String arg, Map<String, Object> data) {
        log.debug("CoalesceModifier: arg='{}'", arg);
        String[] parts = splitArgs(arg);
        
        if (parts.length < 2) {
            log.debug("CoalesceModifier: less than 2 args, returning ''");
            return "";
        }
        
        String value = parts[0].trim();
        String defaultValue = parts[1].trim();
        
        // Убираем кавычки из default
        defaultValue = stripQuotes(defaultValue);
        log.debug("CoalesceModifier: value='{}', default='{}'", value, defaultValue);
        
        if (value.isEmpty()) {
            log.debug("CoalesceModifier: value is empty, returning default '{}'", defaultValue);
            return defaultValue;
        }
        
        log.debug("CoalesceModifier: returning '{}'", value);
        return value;
    }
    
    private String stripQuotes(String s) {
        if ((s.startsWith("\"") && s.endsWith("\"")) ||
            (s.startsWith("'") && s.endsWith("'"))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }
    
    private String[] splitArgs(String args) {
        java.util.List<String> result = new java.util.ArrayList<>();
        StringBuilder current = new StringBuilder();
        int depth = 0;
        boolean inQuote = false;
        char quoteChar = 0;
        
        for (int i = 0; i < args.length(); i++) {
            char c = args.charAt(i);
            
            if (inQuote) {
                current.append(c);
                if (c == quoteChar) {
                    inQuote = false;
                }
            } else {
                if (c == '"' || c == '\'') {
                    inQuote = true;
                    quoteChar = c;
                    current.append(c);
                } else if (c == '(') {
                    depth++;
                    current.append(c);
                } else if (c == ')') {
                    depth--;
                    current.append(c);
                } else if (c == ',' && depth == 0) {
                    result.add(current.toString().trim());
                    current = new StringBuilder();
                } else {
                    current.append(c);
                }
            }
        }
        
        if (current.length() > 0) {
            result.add(current.toString().trim());
        }
        
        return result.toArray(new String[0]);
    }
}
