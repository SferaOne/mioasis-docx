# REST API

Справочник эндпоинтов REST API. Базовый путь — `/api/templates`.

Swagger UI: `http://localhost:8080/swagger-ui.html`. OpenAPI JSON: `http://localhost:8080/api-docs`.

## Обработка шаблона через multipart

```
POST /api/templates/process
Content-Type: multipart/form-data
```

Принимает файл шаблона и JSON с данными, возвращает обработанный документ.

### Параметры

| Параметр | Тип | Обязательный | Описание |
|----------|-----|--------------|----------|
| `template` | file | да | Файл шаблона `.docx` |
| `data` | string (JSON) | да | JSON с данными для подстановки |

### Ответ

- `200 OK` — `application/octet-stream`, бинарный файл документа
- `400 Bad Request` — неподдерживаемый формат файла или неверный JSON
- `500 Internal Server Error` — ошибка обработки шаблона

### Пример

```bash
curl -X POST http://localhost:8080/api/templates/process \
  -F "template=@templates/template.docx" \
  -F 'data={"company": "My Company", "items": [{"name": "Item 1", "value": "100"}]}' \
  -o output.docx
```

## Обработка шаблона через JSON

```
POST /api/templates/process-json
Content-Type: application/json
```

Принимает JSON с путём к шаблону и данными, возвращает статус обработки. Файл результата записывается на сервер.

### Тело запроса

| Поле | Тип | Обязательное | Описание |
|------|-----|--------------|----------|
| `templatePath` | string | да | Путь к файлу шаблона `.docx` |
| `data` | object | да | JSON с данными для подстановки |
| `outputPath` | string | нет | Путь к выходному файлу. Если не задан — `output/output.<ext>` |

### Пример запроса

```json
{
  "templatePath": "templates/invoice.docx",
  "data": {
    "company": "My Company",
    "items": [{"name": "Item 1", "value": "100"}]
  },
  "outputPath": "output/invoice.docx"
}
```

### Пример успешного ответа

```json
{
  "status": "SUCCESS",
  "message": "Template processed successfully",
  "outputPath": "output/invoice.docx",
  "fileSize": 15234
}
```

### Пример ответа с ошибкой

```json
{
  "status": "FAILED",
  "message": "Template file not found",
  "error": {
    "code": "TEMPLATE_NOT_FOUND",
    "message": "Template file not found: templates/missing.docx"
  }
}
```

### Коды ошибок

| Код | Условие |
|-----|---------|
| `VALIDATION_ERROR` | Не пройдена валидация тела запроса |
| `TEMPLATE_NOT_FOUND` | Файл шаблона не существует |
| `PROCESSING_ERROR` | Ошибка при обработке шаблона |

### Статусы

- `200 OK` — успешная обработка или ошибка валидации/отсутствия файла
- `400 Bad Request` — ошибка валидации
- `500 Internal Server Error` — ошибка обработки

## Поддерживаемые форматы

```
GET /api/templates/formats
```

Возвращает информацию о поддерживаемых форматах и тегах.

### Пример ответа

```json
{
  "docx": {
    "description": "Microsoft Word Document",
    "extension": ".docx",
    "supportedTags": [
      "{{ variable }}",
      "{%tr for item in items %}...{%tr endfor %}",
      "{%tc for item in items %}...{%tc endfor %}",
      "{% include file.docx %}",
      "{% from file.docx import block_name %}",
      "{{md markdown_variable }}"
    ]
  }
}
```

## Язык сообщений об ошибках

Язык сообщений об ошибках в документе задаётся параметром `mioasis.errors.language` (`en` или `ru`). Подробнее — в [справочнике конфигурации](configuration.md).
