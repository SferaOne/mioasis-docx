package ru.mioasis.docx.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.*;
import java.nio.file.*;
import java.util.*;

import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.*;
import org.springframework.http.*;
import org.springframework.validation.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import com.fasterxml.jackson.databind.ObjectMapper;
import ru.mioasis.docx.engine.TemplateEngine;
import ru.mioasis.docx.api.dto.ProcessTemplateRequest;
import ru.mioasis.docx.api.dto.ProcessTemplateResponse;

/**
 * REST API контроллер для обработки шаблонов документов.
 */
@Slf4j
@RestController
@RequestMapping("/api/templates")
@Tag(name = "Template Processing", description = "API для обработки шаблонов DOCX документов")
public class TemplateController {
    
    @Value("${mioasis.templates.dir:./templates}")
    private String templatesDir;
    
    @Value("${mioasis.output.dir:./output}")
    private String outputDir;

    @Value("${mioasis.errors.language:en}")
    private String errorLanguage;
    
    /**
     * Обработка шаблона DOCX
     * 
     * @param template файл шаблона (.docx)
     * @param dataJson JSON с данными для подстановки
     * @return обработанный документ
     */
    @PostMapping(value = "/process", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(
        summary = "Обработка шаблона документа",
        description = "Принимает шаблон DOCX и JSON с данными, возвращает заполненный документ"
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Документ успешно обработан",
            content = @Content(
                mediaType = "application/octet-stream",
                schema = @Schema(type = "string", format = "binary")
            )
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Неверный формат файла или данные",
            content = @Content
        ),
        @ApiResponse(
            responseCode = "500",
            description = "Ошибка при обработке шаблона",
            content = @Content
        )
    })
    public ResponseEntity<byte[]> processTemplate(
            @Parameter(description = "Файл шаблона (.docx)", required = true)
            @RequestParam("template") MultipartFile template,
            
            @Parameter(
                description = "JSON с данными для подстановки. Пример: {\"company\": \"My Company\", \"items\": [{\"name\": \"Item 1\", \"value\": \"100\"}]}",
                required = true,
                schema = @Schema(type = "string")
            )
            @RequestParam("data") String dataJson) throws IOException {
        
        // Проверка формата файла
        String fileName = template.getOriginalFilename();
        if (fileName == null || !fileName.endsWith(".docx")) {
            return ResponseEntity.badRequest()
                .body("Unsupported file format. Only .docx is supported".getBytes());
        }
        
        // Декодирование JSON данных
        ObjectMapper objectMapper = new ObjectMapper();
        Map<String, Object> data;
        try {
            data = objectMapper.readValue(dataJson, Map.class);
        } catch (Exception e) {
            return ResponseEntity.badRequest()
                .body(("Invalid JSON data: " + e.getMessage()).getBytes());
        }
        
        try {
            // Сохранение шаблона во временную директорию
            Path templatePath = Files.createTempFile("template_", "." + getFileExtension(fileName));
            template.transferTo(templatePath.toFile());
            
            // Создание выходного файла
            Path outputPath = Paths.get(outputDir);
            if (!Files.exists(outputPath)) {
                Files.createDirectories(outputPath);
            }
            Path outputFile = outputPath.resolve("output." + getFileExtension(fileName));
            
            // Обработка шаблона
            TemplateEngine engine = new TemplateEngine(templatePath, data)
                .withErrorLanguage(errorLanguage);
            Path resultPath = engine.process(outputFile);
            
            // Чтение результата
            byte[] resultBytes = Files.readAllBytes(resultPath);
            
            // Удаление временного шаблона
            Files.deleteIfExists(templatePath);
            
            // Возврат файла
            return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, 
                    "attachment; filename=\"" + resultPath.getFileName() + "\"")
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(resultBytes);
                
        } catch (Exception e) {
            log.error("Error processing template: {}", e.getMessage(), e);
            return ResponseEntity.internalServerError()
                .body(("Error processing template: " + e.getMessage()).getBytes());
        }
    }
    
    /**
     * Обработка шаблона через JSON request body
     */
    @PostMapping(value = "/process-json", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
        summary = "Обработка шаблона через JSON",
        description = "Принимает JSON с путём к шаблону и данными, возвращает статус обработки"
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Запрос успешно обработан",
            content = @Content(
                schema = @Schema(implementation = ProcessTemplateResponse.class)
            )
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Неверные данные запроса",
            content = @Content
        )
    })
    public ResponseEntity<ProcessTemplateResponse> processTemplateJson(
            @Parameter(description = "Запрос с данными шаблона", required = true)
            @Valid @RequestBody ProcessTemplateRequest request,
            BindingResult bindingResult) throws IOException {
        
        if (bindingResult.hasErrors()) {
            ProcessTemplateResponse errorResponse = ProcessTemplateResponse.builder()
                .status("FAILED")
                .message("Validation failed")
                .error(ProcessTemplateResponse.ErrorInfo.builder()
                    .code("VALIDATION_ERROR")
                    .message(bindingResult.getFieldErrors().get(0).getDefaultMessage())
                    .build())
                .build();
            return ResponseEntity.badRequest().body(errorResponse);
        }
        
        try {
            Path templatePath = Paths.get(request.getTemplatePath()).normalize();
            if (!Files.exists(templatePath)) {
                ProcessTemplateResponse errorResponse = ProcessTemplateResponse.builder()
                    .status("FAILED")
                    .message("Template file not found")
                    .error(ProcessTemplateResponse.ErrorInfo.builder()
                        .code("TEMPLATE_NOT_FOUND")
                        .message("Template file not found: " + request.getTemplatePath())
                        .build())
                    .build();
                return ResponseEntity.badRequest().body(errorResponse);
            }
            
            // Создание выходного файла
            Path outputPath;
            String outputPathStr = request.getOutputPath();
            if (outputPathStr != null) {
                outputPath = Paths.get(outputPathStr).normalize();
            } else {
                outputPath = Paths.get(outputDir, "output." + getFileExtension(templatePath.getFileName().toString()));
            }
            
            if (!Files.exists(outputPath.getParent())) {
                Files.createDirectories(outputPath.getParent());
            }
            
            // Обработка шаблона
            ObjectMapper objectMapper = new ObjectMapper();
            Map<String, Object> data = objectMapper.convertValue(request.getData(), Map.class);
            
            TemplateEngine engine = new TemplateEngine(templatePath, data)
                .withErrorLanguage(errorLanguage);
            Path resultPath = engine.process(outputPath);
            
            // Получение информации о файле
            long fileSize = Files.size(resultPath);
            
            ProcessTemplateResponse response = ProcessTemplateResponse.builder()
                .status("SUCCESS")
                .message("Template processed successfully")
                .outputPath(resultPath.toString())
                .fileSize(fileSize)
                .build();
            
            return ResponseEntity.ok(response);
            
        } catch (Exception e) {
            log.error("Error processing template: {}", e.getMessage(), e);
            ProcessTemplateResponse errorResponse = ProcessTemplateResponse.builder()
                .status("FAILED")
                .message("Error processing template")
                .error(ProcessTemplateResponse.ErrorInfo.builder()
                    .code("PROCESSING_ERROR")
                    .message(e.getMessage())
                    .build())
                .build();
            return ResponseEntity.internalServerError().body(errorResponse);
        }
    }
    
    /**
     * Получение информации о поддерживаемых форматах
     */
    @GetMapping("/formats")
    @Operation(
        summary = "Получить список поддерживаемых форматов",
        description = "Возвращает информацию о поддерживаемых форматах документов и тегах"
    )
    @ApiResponse(
        responseCode = "200",
        description = "Список форматов успешно получен",
        content = @Content(
            schema = @Schema(implementation = Map.class)
        )
    )
    public ResponseEntity<Map<String, Object>> getSupportedFormats() {
        Map<String, Object> formats = new LinkedHashMap<>();
        formats.put("docx", Map.of(
            "description", "Microsoft Word Document",
            "extension", ".docx",
            "supportedTags", List.of(
                "{{ variable }}",
                "{%tr for item in items %}...{%tr endfor %}",
                "{%tc for item in items %}...{%tc endfor %}",
                "{% include file.docx %}",
                "{% from file.docx import block_name %}",
                "{{md markdown_variable }}"
            )
        ));
        
        return ResponseEntity.ok(formats);
    }
    
    /**
     * Получение расширения файла
     */
    private String getFileExtension(String fileName) {
        int lastDot = fileName.lastIndexOf('.');
        return lastDot > 0 ? fileName.substring(lastDot + 1) : "";
    }
}
