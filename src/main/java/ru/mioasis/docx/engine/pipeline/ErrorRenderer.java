package ru.mioasis.docx.engine.pipeline;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.xwpf.usermodel.*;
import ru.mioasis.docx.document.docx.DocxDocument;

/**
 * Вставляет накопленные ошибки обработки в документ.
 *
 * Для DOCX: добавляет ошибки в виде комментариев Word, привязанных к строкам,
 *           где произошла ошибка. Если привязка к строке невозможна —
 *           добавляет раздел с ошибками в конец документа.
 */
@Slf4j
public class ErrorRenderer {

    private final List<EngineError> errors;
    private final ErrorMessages messages;

    /** Паттерн параграфа DOCX: <w:p ...>...</w:p> */
    private static final Pattern DOCX_PARA_PATTERN = Pattern.compile(
        "<w:p[^>]*>.*?</w:p>", Pattern.DOTALL
    );

    /** Паттерн текстового элемента DOCX: <w:t ...>текст</w:t> */
    private static final Pattern DOCX_TEXT_PATTERN = Pattern.compile(
        "<w:t[^>]*>(.*?)</w:t>", Pattern.DOTALL
    );

    public ErrorRenderer(List<EngineError> errors) {
        this.errors = errors != null ? errors : List.of();
        this.messages = new ErrorMessages();
    }

    public ErrorRenderer(List<EngineError> errors, String language) {
        this.errors = errors != null ? errors : List.of();
        this.messages = new ErrorMessages(language);
    }

    /**
     * Основной метод рендеринга ошибок в DOCX как комментариев, привязанных к строкам.
     * Работает через сериализацию → ZIP-обработку → перезагрузку документа.
     * Если привязка невозможна — добавляет раздел с ошибками в конец документа.
     */
    public void renderErrorsInDocx(DocxDocument docxDoc) {
        if (errors.isEmpty()) {
            return;
        }

        log.info("Rendering {} error(s) in DOCX as comments", errors.size());

        try {
            // 1. Сериализуем документ в байты
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            docxDoc.getRawDocument().write(baos);
            byte[] zipBytes = baos.toByteArray();

            // 2. Добавляем комментарии через ZIP-обработку
            byte[] result = addCommentsToZip(zipBytes);

            // 3. Перезагружаем документ
            docxDoc.reloadFromBytes(result);
            log.debug("Errors rendered as comments successfully");
        } catch (Exception e) {
            log.error("Failed to render errors as comments, falling back to section: {}", e.getMessage(), e);
            renderInDocx(docxDoc.getRawDocument());
        }
    }

    /**
     * Добавляет ошибки как комментарии Word в ZIP-архив DOCX.
     * Работает на уровне XML, вставляя commentReference в параграфы и
     * создавая/обновляя word/comments.xml.
     */
    private byte[] addCommentsToZip(byte[] zipBytes) throws IOException {
        // Читаем все записи из ZIP
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entries.put(entry.getName(), zis.readAllBytes());
            }
        }

        // Получаем document.xml
        byte[] documentXmlBytes = entries.get("word/document.xml");
        if (documentXmlBytes == null) {
            log.warn("word/document.xml not found in DOCX");
            return zipBytes;
        }

        String documentXml = new String(documentXmlBytes, StandardCharsets.UTF_8);

        // Собираем параграфы с их текстом и индексами
        List<ParaInfo> paragraphs = extractParagraphsWithText(documentXml);

        // Создаём комментарии в XML
        String commentsXml = buildCommentsXml(errors, paragraphs);
        entries.put("word/comments.xml", commentsXml.getBytes(StandardCharsets.UTF_8));

        // Добавляем commentReference в document.xml
        documentXml = addCommentReferencesToDocument(documentXml, errors, paragraphs);
        entries.put("word/document.xml", documentXml.getBytes(StandardCharsets.UTF_8));

        // Обновляем [Content_Types].xml, если нужно
        byte[] ctBytes = entries.get("[Content_Types].xml");
        if (ctBytes != null) {
            String contentTypes = new String(ctBytes, StandardCharsets.UTF_8);
            if (!contentTypes.contains("word/comments.xml")) {
                String overrideEntry = "<Override PartName=\"/word/comments.xml\" " +
                    "ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.comments+xml\"/>";
                contentTypes = contentTypes.replace("</Types>", overrideEntry + "</Types>");
                entries.put("[Content_Types].xml", contentTypes.getBytes(StandardCharsets.UTF_8));
            }
        }

        // Обновляем word/_rels/document.xml.rels, если нужно
        byte[] relsBytes = entries.get("word/_rels/document.xml.rels");
        if (relsBytes != null) {
            String relsXml = new String(relsBytes, StandardCharsets.UTF_8).trim();
            if (relsXml.isEmpty()) {
                // Создаём структуру Relationships, если файл пуст
                relsXml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "</Relationships>";
            }
            if (!relsXml.contains("comments.xml")) {
                String relEntry = "<Relationship Id=\"rIdComments\" " +
                    "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/comments\" " +
                    "Target=\"comments.xml\"/>";
                relsXml = relsXml.replace("</Relationships>", relEntry + "</Relationships>");
                entries.put("word/_rels/document.xml.rels", relsXml.getBytes(StandardCharsets.UTF_8));
            }
        } else {
            // Создаём файл отношений, если его нет
            String relsXml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rIdComments\" "
                + "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/comments\" "
                + "Target=\"comments.xml\"/>"
                + "</Relationships>";
            entries.put("word/_rels/document.xml.rels", relsXml.getBytes(StandardCharsets.UTF_8));
        }

        // Записываем обратно в ZIP
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }

    /**
     * Извлекает параграфы из document.xml с их текстом и порядковым номером.
     */
    private List<ParaInfo> extractParagraphsWithText(String documentXml) {
        List<ParaInfo> result = new ArrayList<>();
        Matcher m = DOCX_PARA_PATTERN.matcher(documentXml);
        int index = 0;
        while (m.find()) {
            String paraXml = m.group(0);
            String text = extractTextFromPara(paraXml);
            // Запоминаем позицию в исходном XML для последующей вставки commentReference
            result.add(new ParaInfo(index, text, m.start(), m.end()));
            index++;
        }
        return result;
    }

    /**
     * Извлекает текст из XML параграфа.
     */
    private String extractTextFromPara(String paraXml) {
        StringBuilder text = new StringBuilder();
        Matcher m = DOCX_TEXT_PATTERN.matcher(paraXml);
        while (m.find()) {
            text.append(decodeXml(m.group(1)));
        }
        return text.toString().trim();
    }

    /**
     * Строит XML для word/comments.xml на основе списка ошибок.
     * Каждая ошибка с привязкой к параграфу становится отдельным комментарием.
     * Ошибки без привязки добавляются как комментарии к последнему параграфу
     * или создают отдельный параграф в конце.
     * Порядок комментариев должен совпадать с порядком в addCommentReferencesToDocument:
     * сначала привязанные к параграфам, затем непривязанные.
     */
    private String buildCommentsXml(List<EngineError> errors, List<ParaInfo> paragraphs) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
        sb.append("<w:comments xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"");
        sb.append(" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">");

        LocalDateTime now = LocalDateTime.now();
        String dateStr = now.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME).replace("T", "T") + "Z";

        // Сортируем ошибки: сначала привязанные к параграфам, затем непривязанные
        // (порядок должен совпадать с addCommentReferencesToDocument)
        List<EngineError> anchoredErrors = new ArrayList<>();
        List<EngineError> unanchoredErrors = new ArrayList<>();
        for (EngineError error : errors) {
            if (error.getParagraphIndex() >= 0 && error.getParagraphIndex() < paragraphs.size()) {
                anchoredErrors.add(error);
            } else {
                unanchoredErrors.add(error);
            }
        }

        int commentId = 0;
        for (EngineError error : anchoredErrors) {
            commentId = appendCommentXml(sb, error, commentId, paragraphs, now, dateStr);
        }
        for (EngineError error : unanchoredErrors) {
            commentId = appendCommentXml(sb, error, commentId, paragraphs, now, dateStr);
        }

        sb.append("</w:comments>");
        return sb.toString();
    }

    /**
     * Добавляет XML одного комментария в comments.xml.
     */
    private int appendCommentXml(StringBuilder sb, EngineError error, int commentId,
                                  List<ParaInfo> paragraphs, LocalDateTime now, String dateStr) {
        String errorText = formatErrorMessage(commentId + 1, error);
        // Определяем текст параграфа для комментария
        String paraText = "";
        if (error.getParagraphIndex() >= 0 && error.getParagraphIndex() < paragraphs.size()) {
            paraText = paragraphs.get(error.getParagraphIndex()).text;
        } else if (error.getParagraphText() != null) {
            paraText = error.getParagraphText();
        }

        String commentText = errorText;
        if (!paraText.isEmpty()) {
            commentText = errorText + " (" + messages.getLineLabel() + ": \"" + truncateText(paraText, 80) + "\")";
        }

        sb.append("<w:comment w:id=\"").append(commentId)
            .append("\" w:author=\"Word Render Template Engine\" w:date=\"").append(dateStr)
            .append("\" w:initials=\"ME\">");
        sb.append("<w:p>");
        sb.append("<w:pPr><w:rPr><w:color w:val=\"FF0000\"/><w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/></w:rPr></w:pPr>");
        sb.append("<w:r><w:rPr><w:color w:val=\"FF0000\"/><w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/></w:rPr><w:annotationRef/></w:r>");
        sb.append("<w:r><w:rPr><w:color w:val=\"FF0000\"/><w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/></w:rPr>");
        sb.append("<w:t xml:space=\"preserve\">").append(encodeXml(commentText)).append("</w:t>");
        sb.append("</w:r>");
        sb.append("</w:p>");
        sb.append("</w:comment>");

        return commentId + 1;
    }

    /**
     * Добавляет commentReference к параграфам в document.xml.
     * Для ошибок с известным paragraphIndex — привязывает комментарий к параграфу.
     * Для ошибок без paragraphIndex — создаёт специальный параграф в конце body.
     */
    private String addCommentReferencesToDocument(String documentXml,
                                                   List<EngineError> errors,
                                                   List<ParaInfo> paragraphs) {
        // Сортируем ошибки так, чтобы сначала шли с известным paragraphIndex,
        // затем без него
        List<EngineError> anchoredErrors = new ArrayList<>();
        List<EngineError> unanchoredErrors = new ArrayList<>();
        for (EngineError error : errors) {
            if (error.getParagraphIndex() >= 0 && error.getParagraphIndex() < paragraphs.size()) {
                anchoredErrors.add(error);
            } else {
                unanchoredErrors.add(error);
            }
        }

        StringBuilder result = new StringBuilder();
        int lastEnd = 0;
        int commentId = 0;

        // Проходим по параграфам и добавляем commentReference
        Matcher m = DOCX_PARA_PATTERN.matcher(documentXml);
        int paraIndex = 0;

        // Для привязанных ошибок создаём карту: paragraphIndex -> list of commentIds
        Map<Integer, List<Integer>> paraToCommentIds = new LinkedHashMap<>();
        for (int i = 0; i < anchoredErrors.size(); i++) {
            int paraIdx = anchoredErrors.get(i).getParagraphIndex();
            paraToCommentIds.computeIfAbsent(paraIdx, k -> new ArrayList<>()).add(commentId);
            commentId++;
        }

        // Сбрасываем commentId для второго прохода
        commentId = 0;

        while (m.find()) {
            String paraXml = m.group(0);

            // Добавляем текст до текущего параграфа
            result.append(documentXml, lastEnd, m.start());

            // Проверяем, есть ли комментарии для этого параграфа
            List<Integer> commentIds = paraToCommentIds.get(paraIndex);
            if (commentIds != null && !commentIds.isEmpty()) {
                // Добавляем commentReference в конец параграфа
                String modifiedPara = addCommentRefToPara(paraXml, commentIds);
                result.append(modifiedPara);
                commentId += commentIds.size();
            } else {
                result.append(paraXml);
            }

            lastEnd = m.end();
            paraIndex++;
        }

        // Добавляем остаток документа
        result.append(documentXml.substring(lastEnd));

        // Для непривязанных ошибок создаём параграфы в конце body
        if (!unanchoredErrors.isEmpty()) {
            String bodyEnd = "</w:body></w:document>";
            String errorSection = buildErrorSectionForComments(unanchoredErrors, commentId);
            String modified = result.toString();
            if (modified.endsWith(bodyEnd)) {
                modified = modified.substring(0, modified.length() - bodyEnd.length())
                    + errorSection + bodyEnd;
            }
            return modified;
        }

        return result.toString();
    }

    /**
     * Добавляет commentReference теги в конец XML параграфа.
     */
    private String addCommentRefToPara(String paraXml, List<Integer> commentIds) {
        // Вставляем commentReference перед закрывающим </w:p>
        StringBuilder refs = new StringBuilder();
        for (int commentId : commentIds) {
            refs.append("<w:r><w:rPr><w:rStyle w:val=\"CommentReference\"/></w:rPr>")
                .append("<w:commentReference w:id=\"").append(commentId).append("\"/></w:r>");
        }
        return paraXml.replace("</w:p>", refs + "</w:p>");
    }

    /**
     * Строит XML параграфов для непривязанных ошибок в конце документа.
     */
    private String buildErrorSectionForComments(List<EngineError> errors, int startCommentId) {
        StringBuilder sb = new StringBuilder();
        // Добавляем пустой параграф-разделитель
        sb.append("<w:p><w:pPr><w:spacing w:after=\"200\"/></w:pPr></w:p>");
        // Добавляем параграф-заголовок
        sb.append("<w:p><w:pPr><w:pBdr><w:bottom w:val=\"single\" w:sz=\"4\" w:space=\"1\" w:color=\"FF0000\"/></w:pBdr></w:pPr>");
        sb.append("<w:r><w:rPr><w:b/><w:color w:val=\"FF0000\"/><w:sz w:val=\"20\"/></w:rPr>");
        sb.append("<w:t>").append(encodeXml(messages.getErrorSectionTitle())).append("</w:t></w:r></w:p>");

        for (int i = 0; i < errors.size(); i++) {
            String errorText = formatErrorMessage(i + 1, errors.get(i));
            sb.append("<w:p><w:r><w:rPr><w:color w:val=\"FF0000\"/><w:sz w:val=\"18\"/></w:rPr>");
            sb.append("<w:t xml:space=\"preserve\">").append(encodeXml(errorText)).append("</w:t>");
            sb.append("</w:r></w:p>");
        }
        return sb.toString();
    }

    /**
     * Добавляет ошибки в конец DOCX документа (существующий метод, используется как fallback).
     */
    public void renderInDocx(XWPFDocument document) {
        if (errors.isEmpty()) {
            return;
        }

        log.info("Rendering {} error(s) in DOCX", errors.size());

        try {
            addErrorSectionToDocx(document);
        } catch (Exception e) {
            log.error("Failed to render errors in DOCX: {}", e.getMessage(), e);
        }
    }

    private void addErrorSectionToDocx(XWPFDocument document) {
        XWPFParagraph spacer = document.createParagraph();
        spacer.setSpacingAfter(200);

        XWPFParagraph header = document.createParagraph();
        header.setBorderBottom(Borders.SINGLE);

        XWPFRun headerRun = header.createRun();
        headerRun.setBold(true);
        headerRun.setColor("FF0000");
        headerRun.setFontSize(10);
        headerRun.setText(messages.getErrorSectionTitle());

        for (int i = 0; i < errors.size(); i++) {
            EngineError error = errors.get(i);
            String errorText = formatErrorMessage(i + 1, error);

            XWPFParagraph para = document.createParagraph();
            XWPFRun run = para.createRun();
            run.setColor("FF0000");
            run.setFontSize(9);
            run.setText(errorText);
        }
    }

    /**
     * Форматирует текст ошибки для отображения в документе.
     */
    private String formatErrorMessage(int index, EngineError error) {
        StringBuilder sb = new StringBuilder();
        sb.append(index).append(". [");
        sb.append(messages.getErrorTypeName(error.getType()));
        sb.append("] ");
        sb.append(error.getMessage());

        if (error.getSource() != null && !error.getSource().isEmpty()) {
            sb.append(" (").append(messages.getSourceLabel()).append(": ").append(error.getSource()).append(")");
        }

        return sb.toString();
    }

    /**
     * Вспомогательный класс для хранения информации о параграфе.
     */
    private static class ParaInfo {
        final int index;
        final String text;
        final int start;
        final int end;

        ParaInfo(int index, String text, int start, int end) {
            this.index = index;
            this.text = text;
            this.start = start;
            this.end = end;
        }
    }

    /**
     * Декодирует базовые XML-сущности.
     */
    private static String decodeXml(String text) {
        return text
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'");
    }

    /**
     * Кодирует спецсимволы в XML-сущности.
     */
    private static String encodeXml(String text) {
        return text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;");
    }

    /**
     * Усекает текст до указанной длины, добавляя "...".
     */
    private static String truncateText(String text, int maxLength) {
        if (text == null) return "";
        if (text.length() <= maxLength) return text;
        return text.substring(0, maxLength) + "...";
    }
}
