package ru.mioasis.docx.engine.utils;

import org.apache.poi.xwpf.usermodel.*;
import org.apache.xmlbeans.XmlCursor;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.Elements;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.*;

import java.util.*;
import java.util.regex.*;

/**
 * Конвертер HTML в элементы XWPF с сохранением форматирования.
 * Поддерживает базовые HTML-теги: p, br, b, strong, i, em, u, h1-h6,
 * ul, ol, li, table, tr, td, th, span, font, a, div.
 */
public class HtmlToXwpf {

    private static final Set<String> BLOCK_TAGS = Set.of(
        "p", "div", "h1", "h2", "h3", "h4", "h5", "h6",
        "ul", "ol", "li", "blockquote", "pre", "table"
    );

    /**
     * Вставляет HTML в документ, начиная с указанного параграфа.
     * Блочные элементы (p, h1-h6, div) создают новые параграфы.
     * Инлайн элементы добавляются в текущий параграф.
     * Исходный параграф переиспользуется для первого блока.
     */
    public static void appendHtmlToParagraph(XWPFParagraph paragraph, String html) {
        if (html == null || html.trim().isEmpty()) {
            return;
        }

        // Очищаем параграф
        clearParagraph(paragraph);

        // Парсим HTML
        Document doc = Jsoup.parseBodyFragment(html);
        FormattingContext ctx = new FormattingContext();

        // Текущий параграф для добавления run'ов
        XWPFParagraph currentParagraph = paragraph;

        // Обрабатываем все дочерние узлы body
        for (Node node : doc.body().childNodes()) {
            if (node instanceof TextNode textNode) {
                String text = textNode.getWholeText();
                if (!text.trim().isEmpty()) {
                    addText(currentParagraph, text.trim(), ctx);
                }
            } else if (node instanceof Element el) {
                String tag = el.tagName().toLowerCase();

                if (tag.equals("table")) {
                    // Таблица — создаём XWPFTable в документе
                    if (!currentParagraph.getRuns().isEmpty()) {
                        currentParagraph = insertNewParagraphAfter(currentParagraph);
                    }
                    currentParagraph = convertTableInParagraph(currentParagraph, el, ctx);
                } else if (BLOCK_TAGS.contains(tag)) {
                    // Блочный элемент — если в currentParagraph уже есть контент,
                    // создаём новый параграф
                    if (!currentParagraph.getRuns().isEmpty()) {
                        currentParagraph = insertNewParagraphAfter(currentParagraph);
                    }
                    // Конвертируем блочный элемент в текущий параграф
                    convertBlockElement(el, currentParagraph, ctx);
                } else if (tag.equals("br")) {
                    addBreak(currentParagraph);
                } else if (tag.equals("hr")) {
                    addBreak(currentParagraph);
                    currentParagraph = insertNewParagraphAfter(currentParagraph);
                } else {
                    // Инлайн элемент — добавляем в текущий параграф
                    convertInlineElement(el, currentParagraph, ctx);
                }
            }
        }
    }

    /**
     * Создаёт новый пустой параграф после указанного.
     * Работает как для параграфов документа, так и для ячеек таблицы.
     */
    private static XWPFParagraph insertNewParagraphAfter(XWPFParagraph refParagraph) {
        XmlCursor cursor = refParagraph.getCTP().newCursor();
        cursor.toEndToken();
        cursor.toNextToken();

        IBody body = refParagraph.getBody();
        if (body instanceof XWPFDocument doc) {
            return doc.insertNewParagraph(cursor);
        } else if (body instanceof XWPFTableCell cell) {
            return cell.insertNewParagraph(cursor);
        }
        // Fallback — добавляем break в текущий параграф
        addBreak(refParagraph);
        return refParagraph;
    }

    /**
     * Конвертирует HTML в список XWPF параграфов.
     */
    public static List<XWPFParagraph> htmlToParagraphs(XWPFDocument document, String html) {
        List<XWPFParagraph> paragraphs = new ArrayList<>();
        if (html == null || html.trim().isEmpty()) {
            return paragraphs;
        }

        Document doc = Jsoup.parseBodyFragment(html);
        convertBlockElements(doc.body().children(), document, paragraphs, new FormattingContext());
        return paragraphs;
    }

    /**
     * Конвертирует HTML-таблицу в XWPFTable.
     */
    public static XWPFTable htmlToTable(XWPFDocument document, String html) {
        Document doc = Jsoup.parseBodyFragment(html);
        Elements tables = doc.select("table");
        if (tables.isEmpty()) {
            return null;
        }

        Element tableEl = tables.first();
        XWPFTable table = document.createTable();
        
        // Удаляем пустую строку, созданную POI
        if (!table.getRows().isEmpty()) {
            table.removeRow(0);
        }

        FormattingContext ctx = new FormattingContext();
        convertTableElement(tableEl, table, ctx);
        return table;
    }

    // ==================== Конвертация элементов ====================

    private static void convertElements(Iterable<Element> elements, XWPFParagraph paragraph, FormattingContext ctx) {
        for (Element el : elements) {
            String tag = el.tagName().toLowerCase();

            if (isInlineElement(tag)) {
                convertInlineElement(el, paragraph, ctx);
            } else if (isBlockElement(tag)) {
                convertBlockElement(el, paragraph, ctx);
            } else if (tag.equals("br")) {
                addBreak(paragraph);
            } else if (tag.equals("hr")) {
                addBreak(paragraph);
                addBreak(paragraph);
            } else {
                // Неизвестный тег — обрабатываем как инлайн, извлекаем текст
                convertInlineElement(el, paragraph, ctx);
            }
        }
    }

    private static void convertBlockElements(Elements elements, XWPFDocument document,
                                             List<XWPFParagraph> paragraphs, FormattingContext ctx) {
        for (Element el : elements) {
            String tag = el.tagName().toLowerCase();

            if (isInlineElement(tag)) {
                // Инлайн элементы в контексте параграфов
                for (XWPFParagraph p : paragraphs) {
                    convertInlineElement(el, p, ctx);
                }
            } else if (isBlockElement(tag)) {
                XWPFParagraph newPara = document.createParagraph();
                convertBlockElement(el, newPara, ctx);
                paragraphs.add(newPara);
            } else if (tag.equals("br")) {
                if (!paragraphs.isEmpty()) {
                    addBreak(paragraphs.get(paragraphs.size() - 1));
                }
            }
        }
    }

    private static void convertInlineElement(Element el, XWPFParagraph paragraph, FormattingContext ctx) {
        String tag = el.tagName().toLowerCase();

        if (el.hasAttr("style")) {
            ctx.mergeStyles(el.attr("style"));
        }

        if (el.hasAttr("class")) {
            applyClassStyles(el.attr("class"), ctx);
        }

        switch (tag) {
            case "b":
            case "strong":
                ctx.bold = true;
                break;
            case "i":
            case "em":
                ctx.italic = true;
                break;
            case "u":
                ctx.underline = true;
                break;
            case "s":
            case "strike":
            case "del":
                ctx.strike = true;
                break;
            case "sup":
                ctx.superscript = true;
                break;
            case "sub":
                ctx.subscript = true;
                break;
            case "a":
                // Гиперссылка — стилизуем как синий подчёркнутый текст
                ctx.underline = true;
                ctx.color = "0000FF";
                break;
            case "code":
                // Inline code — моноширинный шрифт
                ctx.fontFamily = "Courier New";
                break;
            case "font":
                if (el.hasAttr("color")) {
                    ctx.color = el.attr("color");
                }
                if (el.hasAttr("size")) {
                    ctx.fontSize = convertFontSize(el.attr("size"));
                }
                break;
            case "span":
            default:
                // Просто обрабатываем дочерние элементы
                break;
        }

        // Обрабатываем текстовые узлы и вложенные элементы
        for (Node node : el.childNodes()) {
            if (node instanceof TextNode textNode) {
                addText(paragraph, textNode.text(), ctx);
            } else if (node instanceof Element childEl) {
                convertInlineElement(childEl, paragraph, ctx);
            }
        }

        // Восстанавливаем стиль
        if (el.hasAttr("style")) {
            ctx.revert();
        }
        switch (tag) {
            case "b": case "strong": ctx.bold = false; break;
            case "i": case "em": ctx.italic = false; break;
            case "u": ctx.underline = false; break;
            case "s": case "strike": case "del": ctx.strike = false; break;
            case "sup": ctx.superscript = false; break;
            case "sub": ctx.subscript = false; break;
            case "a": ctx.underline = false; ctx.color = null; break;
            case "code": ctx.fontFamily = null; break;
            case "font":
                if (el.hasAttr("color")) ctx.color = null;
                if (el.hasAttr("size")) ctx.fontSize = null;
                break;
        }
    }

    private static void convertBlockElement(Element el, XWPFParagraph paragraph, FormattingContext ctx) {
        String tag = el.tagName().toLowerCase();

        // Сохраняем текущее состояние для восстановления
        FormattingState savedState = new FormattingState(ctx);

        // Заголовки
        if (tag.startsWith("h") && tag.length() == 2) {
            try {
                int level = Integer.parseInt(tag.substring(1));
                ctx.headingLevel = level;
                ctx.fontSize = convertHeadingFontSize(level);
                ctx.bold = true;
            } catch (NumberFormatException ignored) {}
        }

        // Списки
        if (tag.equals("ul")) {
            ctx.listType = "bullet";
            ctx.listIndent = true;
        } else if (tag.equals("ol")) {
            ctx.listType = "number";
            ctx.listIndent = true;
            ctx.listIndex = 1;
        }

        if (el.hasAttr("style")) {
            ctx.mergeStyles(el.attr("style"));
        }

        // Текущий параграф для добавления run'ов
        XWPFParagraph currentParagraph = paragraph;

        // Конвертируем дочерние элементы
        for (Node node : el.childNodes()) {
            if (node instanceof TextNode textNode) {
                String text = textNode.text();
                if (!text.isEmpty()) {
                    addText(currentParagraph, text, ctx);
                }
            } else if (node instanceof Element childEl) {
                String childTag = childEl.tagName().toLowerCase();

                if (BLOCK_TAGS.contains(childTag)) {
                    // Вложенный блочный элемент — создаём новый параграф
                    if (!currentParagraph.getRuns().isEmpty()) {
                        currentParagraph = insertNewParagraphAfter(currentParagraph);
                    }
                    convertBlockElement(childEl, currentParagraph, ctx);
                } else if (childTag.equals("br")) {
                    addBreak(currentParagraph);
                } else {
                    // Инлайн элемент
                    convertInlineElement(childEl, currentParagraph, ctx);
                }
            }
        }

        // Восстанавливаем стиль
        ctx.bold = savedState.bold;
        ctx.italic = savedState.italic;
        ctx.underline = savedState.underline;
        ctx.strike = savedState.strike;
        ctx.superscript = savedState.superscript;
        ctx.subscript = savedState.subscript;
        ctx.fontSize = savedState.fontSize;
        ctx.color = savedState.color;
        ctx.fontFamily = savedState.fontFamily;
        ctx.headingLevel = savedState.headingLevel;
        ctx.listType = savedState.listType;
        ctx.listIndent = savedState.listIndent;
        ctx.listIndex = savedState.listIndex;
    }

    private static void convertTableElement(Element tableEl, XWPFTable table, FormattingContext ctx) {
        // Собираем выравнивания колонок из строки-разделителя (первая строка <tr> с <th>)
        // CommonMark генерирует align="left|center|right" на <th> и <td>
        List<String> columnAlignments = new ArrayList<>();

        Elements rows = tableEl.select("tr");
        int colCount = 0;

        for (int i = 0; i < rows.size(); i++) {
            Element rowEl = rows.get(i);
            XWPFTableRow poiRow;
            if (i == 0) {
                poiRow = table.createRow();
            } else {
                poiRow = table.createRow();
            }

            // Используем extractCellsFromRow для обработки текста прямо в <tr>
            List<Element> cells = extractCellsFromRow(rowEl);
            if (i == 0) {
                colCount = cells.size();
                // Извлекаем выравнивания из заголовков первой строки
                for (Element cellEl : cells) {
                    columnAlignments.add(getCellAlignment(cellEl));
                }
            }

            for (int j = 0; j < colCount; j++) {
                XWPFTableCell cell;
                if (j < poiRow.getTableCells().size()) {
                    cell = poiRow.getTableCells().get(j);
                } else {
                    cell = poiRow.createCell();
                }

                if (j < cells.size()) {
                    Element cellEl = cells.get(j);
                    String cellTag = cellEl.tagName().toLowerCase();

                    // Очищаем ячейку
                    clearCell(cell);

                    XWPFParagraph cellPara = cell.getParagraphs().isEmpty()
                            ? cell.addParagraph()
                            : cell.getParagraphs().get(0);

                    // Заголовки
                    if (cellTag.equals("th")) {
                        ctx.bold = true;
                    }

                    // Применяем выравнивание к параграфу в ячейке.
                    // Приоритет: явный align ячейки > выравнивание колонки из заголовка.
                    String alignment = getCellAlignment(cellEl);
                    if (alignment == null && j < columnAlignments.size()) {
                        alignment = columnAlignments.get(j);
                    }
                    applyCellAlignment(cellPara, alignment);

                    // Конвертируем содержимое
                    for (Node node : cellEl.childNodes()) {
                        if (node instanceof TextNode textNode) {
                            addText(cellPara, textNode.text(), ctx);
                        } else if (node instanceof Element childEl) {
                            convertElements(List.of(childEl), cellPara, ctx);
                        }
                    }

                    ctx.bold = false;
                } else if (j < columnAlignments.size()) {
                    // Пустая ячейка — всё равно применяем выравнивание колонки
                    XWPFParagraph cellPara = cell.getParagraphs().isEmpty()
                            ? cell.addParagraph()
                            : cell.getParagraphs().get(0);
                    applyCellAlignment(cellPara, columnAlignments.get(j));
                }
            }
        }
    }

    /**
     * Извлекает выравнивание из HTML-атрибута align ячейки.
     * CommonMark GFM Tables генерирует align="left|center|right".
     * Возвращает null, если атрибут отсутствует или некорректен.
     */
    private static String getCellAlignment(Element cellEl) {
        if (cellEl.hasAttr("align")) {
            String align = cellEl.attr("align").toLowerCase().trim();
            if (align.equals("left") || align.equals("center") || align.equals("right")) {
                return align;
            }
        }
        // Также проверяем style="text-align: ..."
        if (cellEl.hasAttr("style")) {
            String style = cellEl.attr("style").toLowerCase();
            if (style.contains("text-align")) {
                String[] parts = style.split("text-align:\s*");
                if (parts.length > 1) {
                    String value = parts[1].split("[;,]")[0].trim();
                    if (value.equals("left") || value.equals("center") || value.equals("right")) {
                        return value;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Применяет выравнивание к параграфу в ячейке таблицы.
     *
     * @param paragraph  параграф ячейки
     * @param alignment  "left", "center", "right" или null (по умолчанию)
     */
    private static void applyCellAlignment(XWPFParagraph paragraph, String alignment) {
        if (alignment == null) {
            return;
        }
        switch (alignment) {
            case "left" -> paragraph.setAlignment(ParagraphAlignment.LEFT);
            case "center" -> paragraph.setAlignment(ParagraphAlignment.CENTER);
            case "right" -> paragraph.setAlignment(ParagraphAlignment.RIGHT);
            default -> { /* без изменений */ }
        }
    }

    /**
     * Создаёт XWPFTable из HTML-таблицы и возвращает новый параграф для продолжения.
     * Таблица вставляется сразу после указанного параграфа.
     */
    private static XWPFParagraph convertTableInParagraph(XWPFParagraph refParagraph, Element tableEl, FormattingContext ctx) {
        IBody body = refParagraph.getBody();

        if (body instanceof XWPFDocument doc) {
            // Получаем позицию после refParagraph для вставки таблицы
            XmlCursor cursor = refParagraph.getCTP().newCursor();
            cursor.toEndToken();
            cursor.toNextToken();

            // Создаём таблицу прямо на этой позиции (избегаем moveXml, который вызывает XmlValueDisconnectedException)
            XWPFTable table = doc.insertNewTbl(cursor);
            cursor.dispose();

            // Удаляем пустую строку, созданную POI
            if (!table.getRows().isEmpty()) {
                table.removeRow(0);
            }

            convertTableElement(tableEl, table, ctx);

            // Создаём новый параграф после таблицы для продолжения контента
            cursor = table.getCTTbl().newCursor();
            cursor.toEndToken();
            cursor.toNextToken();
            XWPFParagraph newPara = doc.insertNewParagraph(cursor);
            cursor.dispose();

            return newPara;
        } else if (body instanceof XWPFTableCell cell) {
            // Вложенные таблицы в ячейках не поддерживаются — выводим как текст
            addText(refParagraph, "[table]", ctx);
            return refParagraph;
        }
        return refParagraph;
    }

    /**
     * Извлекает ячейки (th/td) из строки таблицы, обрабатывая текстовые узлы
     * непосредственно внутри <tr> (создаёт для них неявные <td>).
     * Пример: {@code <tr>Name<th></th></tr>} → [<td>Name</td>, <th></th>]
     */
    private static List<Element> extractCellsFromRow(Element rowEl) {
        // Проверяем, есть ли прямые дочерние th/td
        boolean hasDirectCell = false;
        for (Node node : rowEl.childNodes()) {
            if (node instanceof Element el) {
                String tag = el.tagName().toLowerCase();
                if (tag.equals("th") || tag.equals("td")) {
                    hasDirectCell = true;
                    break;
                }
            }
        }

        if (!hasDirectCell) {
            // Нет прямых th/td — оборачиваем всё содержимое строки в один td
            Element implicitTd = new Element("td");
            implicitTd.html(rowEl.html());
            return List.of(implicitTd);
        }

        // Есть прямые th/td — собираем их, создавая неявные td для текста между ними
        List<Element> result = new ArrayList<>();
        StringBuilder textBuffer = new StringBuilder();

        for (Node node : rowEl.childNodes()) {
            if (node instanceof TextNode textNode) {
                String text = textNode.text().trim();
                if (!text.isEmpty()) {
                    textBuffer.append(text).append(" ");
                }
            } else if (node instanceof Element el) {
                String tag = el.tagName().toLowerCase();
                if (tag.equals("th") || tag.equals("td")) {
                    // Сбрасываем накопленный текст
                    if (textBuffer.length() > 0) {
                        Element implicitTd = new Element("td");
                        implicitTd.text(textBuffer.toString().trim());
                        result.add(implicitTd);
                        textBuffer.setLength(0);
                    }
                    result.add(el);
                } else {
                    // Инлайн элемент — накапливаем как текст
                    textBuffer.append(el.text()).append(" ");
                }
            }
        }

        // Сбрасываем оставшийся текст после последней ячейки
        if (textBuffer.length() > 0) {
            Element implicitTd = new Element("td");
            implicitTd.text(textBuffer.toString().trim());
            result.add(implicitTd);
        }

        return result;
    }

    // ==================== Вспомогательные методы ====================

    private static void addText(XWPFParagraph paragraph, String text, FormattingContext ctx) {
        if (text.isEmpty()) return;

        XWPFRun run = paragraph.createRun();
        run.setText(text);
        applyFormatting(run, ctx);
    }

    private static void applyFormatting(XWPFRun run, FormattingContext ctx) {
        run.setBold(ctx.bold);
        run.setItalic(ctx.italic);
        run.setUnderline(ctx.underline ? UnderlinePatterns.SINGLE : UnderlinePatterns.NONE);
        run.setStrike(ctx.strike);

        if (ctx.superscript) {
            run.setSubscript(VerticalAlign.SUPERSCRIPT);
        } else if (ctx.subscript) {
            run.setSubscript(VerticalAlign.SUBSCRIPT);
        }

        if (ctx.fontSize != null) {
            run.setFontSize(ctx.fontSize);
        }

        if (ctx.color != null) {
            run.setColor(convertColor(ctx.color));
        }

        if (ctx.fontFamily != null) {
            run.setFontFamily(ctx.fontFamily);
        }
    }

    private static void clearParagraph(XWPFParagraph paragraph) {
        for (int i = paragraph.getRuns().size() - 1; i >= 0; i--) {
            paragraph.removeRun(i);
        }
    }

    private static void clearCell(XWPFTableCell cell) {
        while (!cell.getParagraphs().isEmpty()) {
            cell.removeParagraph(0);
        }
    }

    private static void addBreak(XWPFParagraph paragraph) {
        XWPFRun run = paragraph.createRun();
        run.addBreak();
    }

    private static boolean isInlineElement(String tag) {
        return Set.of("span", "font", "b", "strong", "i", "em", "u", "s", "strike",
                "del", "sup", "sub", "a", "code", "abbr", "mark").contains(tag);
    }

    private static boolean isBlockElement(String tag) {
        return Set.of("p", "div", "h1", "h2", "h3", "h4", "h5", "h6",
                "ul", "ol", "li", "table", "blockquote", "pre").contains(tag);
    }

    private static String convertColor(String color) {
        if (color.startsWith("#")) {
            return color.substring(1);
        }
        // Именованные цвета
        Map<String, String> namedColors = Map.of(
                "black", "000000", "white", "FFFFFF", "red", "FF0000",
                "green", "008000", "blue", "0000FF", "yellow", "FFFF00"
        );
        return namedColors.getOrDefault(color.toLowerCase(), "000000");
    }

    private static Integer convertFontSize(String size) {
        try {
            int pointSize = Integer.parseInt(size);
            // HTML font-size (1-7) to points
            int[] sizes = {10, 13, 16, 18, 24, 32, 48};
            if (pointSize >= 1 && pointSize <= 7) {
                return sizes[pointSize - 1];
            }
        } catch (NumberFormatException ignored) {}
        return null;
    }

    private static Integer convertHeadingFontSize(int level) {
        int[] sizes = {36, 30, 26, 24, 20, 18};
        if (level >= 1 && level <= 6) {
            return sizes[level - 1];
        }
        return 16;
    }

    private static void applyClassStyles(String classes, FormattingContext ctx) {
        // Можно добавить стили для конкретных классов
    }

    // ==================== Контекст форматирования ====================

    private static class FormattingContext {
        boolean bold = false;
        boolean italic = false;
        boolean underline = false;
        boolean strike = false;
        boolean superscript = false;
        boolean subscript = false;
        Integer fontSize = null;
        String color = null;
        String fontFamily = null;
        Integer headingLevel = null;
        String listType = null;
        boolean listIndent = false;
        int listIndex = 0;

        // Для восстановления стилей
        private final Deque<FormattingState> stateStack = new ArrayDeque<>();

        void mergeStyles(String styles) {
            FormattingState state = new FormattingState(this);
            stateStack.push(state);

            // Парсим CSS свойства
            String[] props = styles.split(";");
            for (String prop : props) {
                String[] parts = prop.split(":", 2);
                if (parts.length != 2) continue;
                String key = parts[0].trim().toLowerCase();
                String value = parts[1].trim();

                switch (key) {
                    case "font-weight":
                        if (value.contains("bold") || value.matches("\\d+")) {
                            int weight = Integer.parseInt(value.replaceAll("[^0-9]", ""));
                            bold = weight >= 700;
                        }
                        break;
                    case "font-style":
                        italic = value.contains("italic");
                        break;
                    case "text-decoration":
                        underline = value.contains("underline");
                        strike = value.contains("line-through");
                        break;
                    case "color":
                        color = value;
                        break;
                    case "font-size":
                        fontSize = parseFontSize(value);
                        break;
                    case "font-family":
                        fontFamily = parseFontFamily(value);
                        break;
                }
            }
        }

        void revert() {
            if (!stateStack.isEmpty()) {
                FormattingState state = stateStack.pop();
                this.bold = state.bold;
                this.italic = state.italic;
                this.underline = state.underline;
                this.strike = state.strike;
                this.superscript = state.superscript;
                this.subscript = state.subscript;
                this.fontSize = state.fontSize;
                this.color = state.color;
                this.fontFamily = state.fontFamily;
            }
        }

        private static Integer parseFontSize(String value) {
            try {
                // "16px" -> 16
                String num = value.replaceAll("[^0-9.]", "");
                if (num.isEmpty()) return null;
                return (int) Double.parseDouble(num);
            } catch (NumberFormatException e) {
                return null;
            }
        }

        private static String parseFontFamily(String value) {
            // Берём первое имя шрифта, убираем кавычки
            String first = value.split(",")[0].trim();
            return first.replaceAll("\"'", "");
        }
    }

    private static class FormattingState {
        boolean bold;
        boolean italic;
        boolean underline;
        boolean strike;
        boolean superscript;
        boolean subscript;
        Integer fontSize;
        String color;
        String fontFamily;
        Integer headingLevel;
        String listType;
        boolean listIndent;
        int listIndex;

        FormattingState(FormattingContext ctx) {
            this.bold = ctx.bold;
            this.italic = ctx.italic;
            this.underline = ctx.underline;
            this.strike = ctx.strike;
            this.superscript = ctx.superscript;
            this.subscript = ctx.subscript;
            this.fontSize = ctx.fontSize;
            this.color = ctx.color;
            this.fontFamily = ctx.fontFamily;
            this.headingLevel = ctx.headingLevel;
            this.listType = ctx.listType;
            this.listIndent = ctx.listIndent;
            this.listIndex = ctx.listIndex;
        }
    }
}
