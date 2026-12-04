package ru.mioasis.docx.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * DTO для запроса на обработку шаблона (JSON версия)
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Запрос на обработку шаблона")
public class ProcessTemplateRequest {
    
    @NotBlank(message = "Template path is required")
    @Schema(
        description = "Путь к файлу шаблона",
        example = "templates/invoice.docx",
        requiredMode = Schema.RequiredMode.REQUIRED
    )
    private String templatePath;
    
    @NotNull(message = "Data is required")
    @Schema(
        description = "JSON объект с данными для подстановки в шаблон",
        example = "{\"company\": \"My Company\", \"date\": \"2024-01-15\", \"items\": [{\"name\": \"Item 1\", \"value\": \"100\"}]}"
    )
    private Object data;
    
    @Schema(
        description = "Путь к выходному файлу (опционально)",
        example = "output/invoice.docx"
    )
    private String outputPath;
}
