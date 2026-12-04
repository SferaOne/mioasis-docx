package ru.mioasis.docx.engine.utils;

import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTc;

public class CellCopier {

    /**
     * Создает глубокую копию ячейки внутри указанной строки.
     *
     * @param sourceCell Исходная ячейка для копирования
     * @param targetRow  Строка, в которой будет создана новая ячейка
     * @return Полностью инициализированная новая ячейка с контентом и стилями
     */
    public static XWPFTableCell clone(XWPFTableCell sourceCell, XWPFTableRow targetRow) {
        if (sourceCell == null || targetRow == null) {
            throw new IllegalArgumentException("Source cell and target row cannot be null");
        }

        // 1. Создаем новую ячейку на уровне Apache POI (она автоматически генерирует CTTc в XML)
        XWPFTableCell targetCell = targetRow.createCell();

        // 2. Копируем свойства ячейки (границы, заливку, отступы, ширину) через XML-копирование
        if (sourceCell.getCTTc().getTcPr() != null) {
            targetCell.getCTTc().setTcPr(sourceCell.getCTTc().getTcPr());
        }

        // 3. Удаляем дефолтный параграф, который POI автоматически создает в новой ячейке
        while (!targetCell.getParagraphs().isEmpty()) {
            targetCell.removeParagraph(0);
        }

        // 4. Копируем параграфы, их стили и текстовые раны
        for (XWPFParagraph srcParagraph : sourceCell.getParagraphs()) {
            XWPFParagraph tgtParagraph = targetCell.addParagraph();

            // Копируем свойства параграфа (выравнивание, межстрочный интервал)
            if (srcParagraph.getCTP().getPPr() != null) {
                tgtParagraph.getCTP().setPPr(srcParagraph.getCTP().getPPr());
            }

            // Копируем текст и его оформление (жирный, курсив, шрифт, цвет)
            for (XWPFRun srcRun : srcParagraph.getRuns()) {
                XWPFRun tgtRun = tgtParagraph.createRun();

                if (srcRun.getCTR().getRPr() != null) {
                    tgtRun.getCTR().setRPr(srcRun.getCTR().getRPr());
                }

                // Извлекаем текст (включая переносы строк, если они были)
                String text = srcRun.getText(0);
                if (text != null) {
                    tgtRun.setText(text);
                }
            }
        }

        return targetCell;
    }
}
