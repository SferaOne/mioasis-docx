package ru.mioasis.docx.engine.tag.modifier;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * Модификатор {%fn date("pattern", value) %}.
 * Форматирует дату/время.
 * 
 * Примеры:
 *   {%fn date("YYYY MMMM d", {{date}}) %}
 *   {%fn date("dd.MM.yyyy HH:mm", {{createdAt}}) %}
 */
@Slf4j
public class DateModifier extends AbstractModifier implements Modifier {
    
    @Override
    public String getName() {
        return "date";
    }
    
    @Override
    public String apply(String arg, Map<String, Object> data) {
        log.debug("DateModifier: arg='{}'", arg);
        String[] parts = splitArgs(arg);
        
        String pattern = parts.length > 0 ? parts[0] : "yyyy-MM-dd";
        String value = parts.length > 1 ? parts[1] : "";
        
        value = extractValue(value);
        log.debug("DateModifier: pattern='{}', value='{}'", pattern, value);
        
        if (value.isEmpty()) {
            log.debug("DateModifier: value is empty, returning ''");
            return "";
        }
        
        try {
            java.util.Date date = parseDate(value);
            if (date != null) {
                DateTimeFormatter formatter = DateTimeFormatter.ofPattern(pattern);
                LocalDateTime ldt = date.toInstant().atZone(ZoneId.systemDefault()).toLocalDateTime();
                String result = ldt.format(formatter);
                log.debug("DateModifier: formatted to '{}'", result);
                return result;
            }
            log.debug("DateModifier: could not parse date from '{}'", value);
        } catch (Exception e) {
            log.warn("Date modifier failed for pattern={}, value={}", pattern, value, e);
        }
        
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
    
    private java.util.Date parseDate(String value) {
        try {
            LocalDateTime ldt = LocalDateTime.parse(value);
            return java.util.Date.from(ldt.atZone(ZoneId.systemDefault()).toInstant());
        } catch (Exception ignored) {}
        
        try {
            LocalDate ld = LocalDate.parse(value);
            return java.util.Date.from(ld.atStartOfDay(ZoneId.systemDefault()).toInstant());
        } catch (Exception ignored) {}
        
        try {
            long ts = Long.parseLong(value);
            return new java.util.Date(ts);
        } catch (Exception ignored) {}
        
        return null;
    }
}
