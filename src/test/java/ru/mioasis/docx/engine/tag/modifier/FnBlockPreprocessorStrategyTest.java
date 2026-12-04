package ru.mioasis.docx.engine.tag.modifier;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.junit.jupiter.api.Test;

import ru.mioasis.docx.document.docx.DocxDocument;
import ru.mioasis.docx.engine.pipeline.PipelineContext;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Тесты предварительной обработки блоков {@code {%fn ... %}}.
 *
 * Регрессия: POI сериализует пустой {@code <w:rPr></w:rPr>} внутри {@code <w:pPr>}
 * как {@code <w:rPr/>}. Старый regex принимал его за открывающий тег и «съедал»
 * разметку до чужого {@code </w:rPr>}, из-за чего в документе оставался
 * незакрытый {@code <w:r>} и XWPFDocument падал с POIXMLException.
 */
class FnBlockPreprocessorStrategyTest {

    private static final String FN_TEXT =
        "Дата выдачи: {%fn date(dd.MM.YYYY, {{ dates.issue_date }}) %}";

    @Test
    void shouldKeepXmlValidWhenParagraphMarkHasEmptyRunProperties() throws Exception {
        Path template = createTemplateWithFnBlock();
        try {
            DocxDocument document = new DocxDocument(template);
            PipelineContext context = PipelineContext.builder()
                .data(data())
                .document(document)
                .format(PipelineContext.DocumentFormat.DOCX)
                .build();
            context.addStrategy(new FnBlockPreprocessorStrategy());
            context.execute();

            byte[] docxBytes = writeToBytes(document);
            String xml = readDocumentXml(docxBytes);

            assertTrue(xml.contains("$___date(dd.MM.YYYY, {{ dates.issue_date }})"),
                "Блок {%fn %} должен быть заменён на $___date(...)");
            assertFalse(xml.contains("{%fn"), "В документе не должно остаться {%fn %}");

            // Структура XML должна остаться валидной
            assertDoesNotThrow(() -> new XWPFDocument(new ByteArrayInputStream(docxBytes)).close(),
                "Документ после preprocessing должен открываться без POIXMLException");
        } finally {
            Files.deleteIfExists(template);
        }
    }

    @Test
    void shouldPreserveTextRunFormatting() throws Exception {
        Path template = createTemplateWithFnBlock();
        try {
            DocxDocument document = new DocxDocument(template);
            PipelineContext context = PipelineContext.builder()
                .data(data())
                .document(document)
                .format(PipelineContext.DocumentFormat.DOCX)
                .build();
            context.addStrategy(new FnBlockPreprocessorStrategy());
            context.execute();

            String xml = readDocumentXml(writeToBytes(document));
            int textIndex = xml.indexOf("$___date");
            assertTrue(textIndex > 0, "Модификатор должен быть найден в XML");

            int runStart = xml.lastIndexOf("<w:r>", textIndex);
            String run = xml.substring(runStart, textIndex);

            assertTrue(run.contains("TT Norms Regular"),
                "Форматирование текстового run (шрифт) должно сохраниться");
            assertTrue(run.contains("w:sz w:val=\"14\""),
                "Форматирование текстового run (размер) должно сохраниться");
        } finally {
            Files.deleteIfExists(template);
        }
    }

    private Map<String, Object> data() {
        Map<String, Object> dates = new HashMap<>();
        dates.put("issue_date", "2026-10-23");

        Map<String, Object> data = new HashMap<>();
        data.put("dates", dates);
        return data;
    }

    /**
     * Создаёт DOCX, в котором параграф содержит {%fn %} и у параграфа есть
     * пустой {@code <w:rPr/>} (формат знака параграфа), а у run — своё форматирование.
     */
    private Path createTemplateWithFnBlock() throws Exception {
        Path file = Files.createTempFile("fn-block-", ".docx");
        try (XWPFDocument doc = new XWPFDocument()) {
            XWPFParagraph paragraph = doc.createParagraph();
            // Пустой rPr в pPr — именно так выглядят реальные шаблоны Word
            paragraph.getCTP().addNewPPr().addNewRPr();

            XWPFRun run = paragraph.createRun();
            run.setFontFamily("TT Norms Regular");
            run.setFontSize(7);
            run.setText(FN_TEXT);

            try (var out = Files.newOutputStream(file)) {
                doc.write(out);
            }
        }
        return file;
    }

    private byte[] writeToBytes(DocxDocument document) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        document.getRawDocument().write(baos);
        return baos.toByteArray();
    }

    private String readDocumentXml(byte[] docxBytes) throws Exception {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(docxBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if ("word/document.xml".equals(entry.getName())) {
                    return new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        fail("word/document.xml не найден в архиве");
        return "";
    }
}
