package ru.mioasis.docx.engine.tag.modifier;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;

/**
 * Модификатор {%fn round(value, precision) %}.
 * Округляет число. По умолчанию precision = 0.
 * 
 * Примеры:
 *   {%fn round({{value}}) %}
 *   {%fn round({{value}}, 2) %}
 */
@Slf4j
public class RoundModifier extends AbstractModifier implements Modifier {
    
    @Override
    public String getName() {
        return "round";
    }
    
    @Override
    public String apply(String arg, Map<String, Object> data) {
        log.debug("RoundModifier: arg='{}'", arg);
        String[] parts = splitArgs(arg);
        
        if (parts.length == 0) {
            log.debug("RoundModifier: no args, returning ''");
            return "";
        }
        
        String valueStr = parts[0].trim();
        int precision = 0;
        
        if (parts.length > 1) {
            String precisionStr = parts[1].trim();
            try {
                precision = Integer.parseInt(precisionStr);
            } catch (NumberFormatException e) {
                // Оставляем precision = 0
            }
        }
        
        log.debug("RoundModifier: valueStr='{}', precision={}", valueStr, precision);
        
        if (valueStr.isEmpty()) {
            log.debug("RoundModifier: valueStr is empty, returning ''");
            return "";
        }
        
        try {
            BigDecimal decimal = new BigDecimal(valueStr);
            decimal = decimal.setScale(precision, RoundingMode.HALF_UP);
            
            String result;
            if (precision == 0) {
                result = decimal.toBigInteger().toString();
            } else {
                result = decimal.toPlainString();
            }
            log.debug("RoundModifier: rounded to '{}'", result);
            return result;
        } catch (Exception e) {
            log.warn("Round modifier failed for value={}, precision={}", valueStr, precision, e);
            return valueStr;
        }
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
