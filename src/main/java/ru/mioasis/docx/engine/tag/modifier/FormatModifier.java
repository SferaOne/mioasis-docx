package ru.mioasis.docx.engine.tag.modifier;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;

/**
 * Модификатор {%fn format("pattern", value) %}.
 * Форматирует число.
 * 
 * Примеры:
 *   {%fn format(",.2f", {{price}}) %}
 *   {%fn format("#,##0.00", {{amount}}) %}
 */
@Slf4j
public class FormatModifier extends AbstractModifier implements Modifier {
    
    @Override
    public String getName() {
        return "format";
    }
    
    @Override
    public String apply(String arg, Map<String, Object> data) {
        log.debug("FormatModifier: arg='{}'", arg);
        String[] parts = splitArgs(arg);
        
        if (parts.length < 2) {
            log.debug("FormatModifier: less than 2 args, returning ''");
            return "";
        }
        
        String pattern = parts[0].trim();
        String value = parts[1].trim();
        
        pattern = extractValue(pattern);
        value = extractValue(value);
        // Конвертируем Python-style форматирование (.2f, .0f) в Java DecimalFormat pattern
        pattern = convertPythonFormat(pattern);
        log.debug("FormatModifier: pattern='{}', value='{}'", pattern, value);
        
        if (value.isEmpty()) {
            log.debug("FormatModifier: value is empty, returning ''");
            return "";
        }
        
        try {
            BigDecimal decimal = new BigDecimal(value);
            DecimalFormat df = new DecimalFormat(pattern, new java.text.DecimalFormatSymbols(Locale.US));
            String result = df.format(decimal);
            log.debug("FormatModifier: formatted to '{}'", result);
            return result;
        } catch (Exception e) {
            log.warn("Format modifier failed for pattern={}, value={}", pattern, value, e);
            return value;
        }
    }
    
    /**
     * Конвертирует Python-style форматирование в Java DecimalFormat pattern.
     * 
     * Примеры конвертации:
     *   ,.2f → #,##0.00  (с разделителем тысяч)
     *   ,.0f → #,##0     (без десятичных, с разделителем тысяч)
     *   .2f  → 0.00     (без разделителя тысяч)
     *   .0f  → 0        (без десятичных)
     *   #,##0.00 → #,##0.00  (уже Java-паттерн, без изменений)
     */
    private String convertPythonFormat(String pattern) {
        // Уже Java-паттерн (содержит # или 0) — возвращаем как есть
        if (pattern.contains("#") || pattern.contains("0")) {
            return pattern;
        }
        
        // Проверяем паттерн типа .Nf или ,.Nf
        Matcher m = Pattern.compile("^\\,?\\.(\\d+)f$").matcher(pattern);
        if (m.matches()) {
            int decimals = Integer.parseInt(m.group(1));
            boolean hasGrouping = pattern.startsWith(",");
            String decimalPart = "0".repeat(decimals);
            
            if (hasGrouping) {
                return "#,##0." + decimalPart;
            } else {
                return "0." + decimalPart;
            }
        }
        
        // Не распознали — возвращаем как есть
        return pattern;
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
}
