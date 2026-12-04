package ru.mioasis.docx.engine.utils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Утилиты для работы с сырым XML DOCX на уровне строк.
 *
 * POI при сериализации документа записывает пустые элементы в самозакрывающейся
 * форме: {@code <w:rPr></w:rPr>} → {@code <w:rPr/>}. Regex вида
 * {@code <w:rPr[^>]*>.*?</w:rPr>} принимает такой элемент за открывающий тег и
 * «съедает» текст до чужого {@code </w:rPr>}, что ломает структуру XML
 * (например, оставляет незакрытый {@code <w:r>}). Поэтому для извлечения
 * элементов используется поиск с учётом вложенности и самозакрывающихся тегов.
 */
public final class DocxXmlUtils {

    /** Run: {@code <w:r ...>...</w:r>} (самозакрывающиеся {@code <w:r/>} не подходят) */
    private static final Pattern RUN_PATTERN = Pattern.compile(
        "<w:r(?:\\s[^>]*)?>.*?</w:r>", Pattern.DOTALL
    );

    private DocxXmlUtils() {
    }

    /**
     * Находит первое вхождение парного элемента {@code <tag ...>...</tag>}.
     *
     * <p>Самозакрывающиеся элементы ({@code <tag/>}) пропускаются, вложенные
     * элементы того же имени учитываются при поиске закрывающего тега.
     *
     * @param xml     XML-фрагмент для поиска
     * @param tagName имя тега вместе с префиксом, например {@code w:rPr}
     * @return XML-фрагмент элемента или пустая строка, если элемент не найден
     */
    public static String findFirstElement(String xml, String tagName) {
        if (xml == null || tagName == null) {
            return "";
        }

        String openPrefix = "<" + tagName;
        int from = 0;

        while (true) {
            int start = xml.indexOf(openPrefix, from);
            if (start < 0) {
                return "";
            }

            char afterName = charAt(xml, start + openPrefix.length());
            if (afterName != '>' && afterName != '/' && !Character.isWhitespace(afterName)) {
                // Это другой тег с тем же началом имени (например w:rPrChange)
                from = start + openPrefix.length();
                continue;
            }

            int tagEnd = findTagEnd(xml, start);
            if (tagEnd < 0) {
                return "";
            }

            if (xml.charAt(tagEnd - 1) == '/') {
                // Самозакрывающийся элемент — нам нужен парный
                from = tagEnd + 1;
                continue;
            }

            int closeStart = findClosingTag(xml, tagName, tagEnd + 1);
            if (closeStart < 0) {
                return "";
            }

            int end = closeStart + ("</" + tagName + ">").length();
            return xml.substring(start, end);
        }
    }

    /**
     * Возвращает свойства форматирования ({@code <w:rPr>}) первого run,
     * содержащего текст, — именно они должны применяться к объединённому тексту.
     *
     * <p>{@code <w:rPr>} внутри {@code <w:pPr>} описывает формат знака параграфа,
     * а не текста, поэтому брать первое вхождение rPr во всём параграфе нельзя.
     *
     * @param paragraphContent содержимое параграфа (между {@code <w:p>} и {@code </w:p>})
     * @return XML-фрагмент {@code <w:rPr>...</w:rPr>} или пустая строка
     */
    public static String findFirstTextRunProperties(String paragraphContent) {
        if (paragraphContent == null) {
            return "";
        }

        Matcher m = RUN_PATTERN.matcher(paragraphContent);
        String firstRunRPr = null;

        while (m.find()) {
            String run = m.group();
            String rPr = findFirstElement(run, "w:rPr");
            if (run.contains("<w:t>") || run.contains("<w:t ")) {
                return rPr;
            }
            if (firstRunRPr == null) {
                firstRunRPr = rPr;
            }
        }

        return firstRunRPr != null ? firstRunRPr : "";
    }

    /**
     * Находит позицию закрывающего тега с учётом вложенных элементов.
     *
     * @return индекс начала {@code </tagName>} или -1
     */
    private static int findClosingTag(String xml, String tagName, int from) {
        String openPrefix = "<" + tagName;
        String closeTag = "</" + tagName + ">";

        int depth = 1;
        int pos = from;

        while (pos < xml.length()) {
            int nextOpen = xml.indexOf(openPrefix, pos);
            int nextClose = xml.indexOf(closeTag, pos);

            if (nextClose < 0) {
                return -1;
            }

            if (nextOpen >= 0 && nextOpen < nextClose) {
                char afterName = charAt(xml, nextOpen + openPrefix.length());
                int tagEnd = findTagEnd(xml, nextOpen);
                if (tagEnd < 0) {
                    return -1;
                }
                boolean sameTag = afterName == '>' || afterName == '/' || Character.isWhitespace(afterName);
                if (sameTag && xml.charAt(tagEnd - 1) != '/') {
                    depth++;
                }
                pos = tagEnd + 1;
            } else {
                depth--;
                if (depth == 0) {
                    return nextClose;
                }
                pos = nextClose + closeTag.length();
            }
        }

        return -1;
    }

    /**
     * Находит индекс символа {@code >}, завершающего тег, начиная с позиции {@code start}.
     * Учитывает значения атрибутов в кавычках.
     */
    private static int findTagEnd(String xml, int start) {
        boolean inQuote = false;
        char quoteChar = 0;

        for (int i = start; i < xml.length(); i++) {
            char c = xml.charAt(i);
            if (inQuote) {
                if (c == quoteChar) {
                    inQuote = false;
                }
            } else if (c == '"' || c == '\'') {
                inQuote = true;
                quoteChar = c;
            } else if (c == '>') {
                return i;
            }
        }
        return -1;
    }

    private static char charAt(String xml, int index) {
        return index < xml.length() ? xml.charAt(index) : '\0';
    }
}
