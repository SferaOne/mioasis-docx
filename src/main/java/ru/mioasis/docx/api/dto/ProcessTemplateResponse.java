package ru.mioasis.docx.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * DTO для ответа API
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Результат обработки шаблона")
public class ProcessTemplateResponse {
    
    @Schema(
        description = "Статус обработки",
        example = "SUCCESS",
        allowableValues = {"SUCCESS", "FAILED"}
    )
    private String status;
    
    @Schema(
        description = "Сообщение об успехе или ошибке",
        example = "Template processed successfully"
    )
    private String message;
    
    @Schema(
        description = "Путь к результирующему файлу",
        example = "output/invoice.docx"
    )
    private String outputPath;
    
    @Schema(
        description = "Размер файла в байтах",
        example = "15234"
    )
    private Long fileSize;
    
    @Schema(
        description = "Информация об ошибке (если есть)"
    )
    private ErrorInfo error;
    
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ErrorInfo {
        @Schema(description = "Код ошибки", example = "INVALID_TEMPLATE")
        private String code;
        
        @Schema(description = "Сообщение об ошибке", example = "Template file not found")
        private String message;
    }
}
