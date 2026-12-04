package ru.mioasis.docx.engine.tag.modifier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * Модификатор {%fn join(arg1, arg2, ..., separator) %}.
 * Объединяет список элементов.
 * 
 * Разделитель указывается в кавычках (одинарных или двойных).
 * Если нет элементов в кавычках — все аргументы считаются значениями,
 * а разделитель по умолчанию — пустая строка.
 * 
 * Примеры:
 *   {%fn join({{tags}}, ", ") %}
 *   {%fn join({{items}}, "; ") %}
 *   {%fn join(John, Doe) %} → "JohnDoe"
 *   {%fn join(John, ", ", Doe) %} → "John, Doe"
 */
@Slf4j
public class JoinModifier extends AbstractModifier implements Modifier {
    
    @Override
    public String getName() {
        return "join";
    }
    
    @Override
    public String apply(String arg, Map<String, Object> data) {
        log.debug("JoinModifier: arg='{}'", arg);
        String[] parts = splitArgs(arg);
        
        if (parts.length < 2) {
            log.debug("JoinModifier: less than 2 args, returning ''");
            return "";
        }
        
        // Найти последний элемент в кавычках — это разделитель
        int lastQuotedIndex = -1;
        for (int i = parts.length - 1; i >= 0; i--) {
            String part = parts[i].trim();
            if ((part.startsWith("\"") && part.endsWith("\"")) ||
                (part.startsWith("'") && part.endsWith("'"))) {
                lastQuotedIndex = i;
                break;
            }
        }
        
        String separator;
        List<String> items;
        
        if (lastQuotedIndex >= 0) {
            // Есть элемент в кавычках — последний такой элемент является разделителем
            separator = stripQuotes(parts[lastQuotedIndex].trim());
            items = new ArrayList<>();
            for (int i = 0; i < parts.length; i++) {
                if (i == lastQuotedIndex) continue;
                String item = parts[i].trim();
                item = stripQuotes(item);
                if (!item.isEmpty()) {
                    items.add(item);
                }
            }
        } else {
            // Нет элементов в кавычках — все элементы значения, разделитель пустой
            separator = "";
            items = new ArrayList<>();
            for (String part : parts) {
                String item = part.trim();
                item = stripQuotes(item);
                if (!item.isEmpty()) {
                    items.add(item);
                }
            }
        }
        
        if (items.isEmpty()) {
            log.debug("JoinModifier: no items to join, returning ''");
            return "";
        }
        
        String result = String.join(separator, items);
        log.debug("JoinModifier: joined {} items with '{}' to '{}'", items.size(), separator, result);
        return result;
    }
    
    private String stripQuotes(String s) {
        if ((s.startsWith("\"") && s.endsWith("\"")) ||
            (s.startsWith("'") && s.endsWith("'"))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }
    
    /**
     * Разделяет аргументы модификатора по запятой, учитывая кавычки.
     * Поддерживает:
     *   join(joHn dOe, Tornton, ", ") → ["joHn dOe", "Tornton", ", "]
     *   join(joHn dOe, Tornton, ",") → ["joHn dOe", "Tornton", ","]
     *   join(joHn dOe, Tornton) → ["joHn dOe", "Tornton"]
     *     (в последнем случае нет элементов в кавычках, 
     *      поэтому все элементы считаются значениями с пустым разделителем)
     */
    private String[] splitArgs(String args) {
        java.util.List<String> result = new java.util.ArrayList<>();
        StringBuilder current = new StringBuilder();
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
                } else if (c == ',') {
                    result.add(current.toString().trim());
                    current = new StringBuilder();
                } else {
                    current.append(c);
                }
            }
        }
        
        if (!current.isEmpty()) {
            result.add(current.toString().trim());
        }
        
        return result.toArray(new String[0]);
    }
}
